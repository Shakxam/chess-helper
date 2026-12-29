package com.shakxam.chesshelper;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.speech.tts.TextToSpeech;

import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class CaptureService extends Service {

    private static final String TAG = "ChessHelper";
    private static final String CHANNEL_ID = "chess_helper_capture";

    private static final long ANALYSIS_INTERVAL_MS = 400;
    private static final int MAX_ANALYSIS_DIMENSION = 720;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean processing = new AtomicBoolean(false);

    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;

    private ChessBoardDetector detector;
    private PieceRecognizer pieceRecognizer;
    private ExecutorService analysisExecutor;
    private TextToSpeech tts;
    private final AtomicBoolean detectionAnnounced = new AtomicBoolean(false);
    private final AtomicBoolean calibrationAnnounced = new AtomicBoolean(false);
    private int consecutiveDetections = 0;
    private long lastDetectionTime = 0L;

    private volatile boolean running = false;
    private volatile long lastAnalysisTime = 0L;

    private final ImageReader.OnImageAvailableListener imageListener = reader -> {
        if (!running) {
            return;
        }

        long now = System.currentTimeMillis();
        if (now - lastAnalysisTime < ANALYSIS_INTERVAL_MS) {
            Image skipped = reader.acquireLatestImage();
            if (skipped != null) {
                skipped.close();
            }
            return;
        }

        if (!processing.compareAndSet(false, true)) {
            Image skipped = reader.acquireLatestImage();
            if (skipped != null) {
                skipped.close();
            }
            return;
        }

        Image image = reader.acquireLatestImage();
        if (image == null) {
            processing.set(false);
            return;
        }

        lastAnalysisTime = now;

        analysisExecutor.execute(() -> {
            Bitmap bitmap = null;
            Bitmap analysisBitmap = null;

            try {
                bitmap = imageToBitmap(image);

                if (bitmap == null || !running) {
                    return;
                }

                analysisBitmap = downscaleForAnalysis(bitmap);

                ChessBoardDetector.Board board =
                        detector.detect(analysisBitmap);

                if (board != null) {
                    long detectionNow = System.currentTimeMillis();
                    if (detectionNow - lastDetectionTime > 1500) {
                        consecutiveDetections = 0;
                    }
                    lastDetectionTime = detectionNow;
                    consecutiveDetections++;

                    if (consecutiveDetections >= 2
                            && detectionAnnounced.compareAndSet(false, true)
                            && tts != null) {
                        handler.post(() -> {
                            tts.speak(
                                    "Chessboard detected",
                                    TextToSpeech.QUEUE_FLUSH,
                                    null,
                                    "board_detected"
                            );
                            tts.speak(
                                    "Piece recognition is running",
                                    TextToSpeech.QUEUE_ADD,
                                    null,
                                    "piece_recognition_running"
                            );
                        });
                    }
                    PieceRecognizer.Result pieces =
                            pieceRecognizer.recognize(analysisBitmap, board);

                    if (pieces != null) {
                        Log.d(TAG,
                                "Board occupancy: " + pieces.occupiedSquares +
                                        "/64, map=" + pieces.fen +
                                        ", recognized=" + pieces.recognizedPieces +
                                        ", calibrated=" + pieces.calibrated);

                        if (pieces.calibrated
                                && calibrationAnnounced.compareAndSet(false, true)
                                && tts != null) {
                            handler.post(() -> tts.speak(
                                    "Piece recognition calibrated",
                                    TextToSpeech.QUEUE_ADD,
                                    null,
                                    "piece_calibrated"
                            ));
                        }
                    }

                    Log.d(
                            TAG,
                            "Chessboard detected: left=" + board.left +
                                    " top=" + board.top +
                                    " size=" + board.size +
                                    " square=" + board.squareSize()
                    );
                } else {
                    if (System.currentTimeMillis() - lastDetectionTime > 1500) {
                        consecutiveDetections = 0;
                        detectionAnnounced.set(false);
                    }
                }

            } catch (Throwable t) {
                Log.e(TAG, "Frame analysis failed", t);
            } finally {
                if (analysisBitmap != null && analysisBitmap != bitmap) {
                    analysisBitmap.recycle();
                }
                if (bitmap != null) {
                    bitmap.recycle();
                }
                image.close();
                processing.set(false);
            }
        });
    };

    @Override
    public void onCreate() {
        super.onCreate();

        createNotificationChannel();
        detector = new ChessBoardDetector();
        pieceRecognizer = new PieceRecognizer(this);
        analysisExecutor = Executors.newSingleThreadExecutor();
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(java.util.Locale.US);
                tts.setSpeechRate(1.0f);
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopCapture();
            return START_NOT_STICKY;
        }

        startCapture(intent);
        return START_NOT_STICKY;
    }

    private void startCapture(Intent intent) {
        if (running) {
            return;
        }

        startForeground(
                1,
                createNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        );

        MediaProjectionManager manager =
                getSystemService(MediaProjectionManager.class);

        int resultCode = intent.getIntExtra("code", 0);
        Intent data = intent.getParcelableExtra("data");

        if (data == null) {
            stopCapture();
            return;
        }

        projection = manager.getMediaProjection(resultCode, data);

        if (projection == null) {
            stopCapture();
            return;
        }

        projection.registerCallback(
                new MediaProjection.Callback() {
                    @Override
                    public void onStop() {
                        stopCapture();
                    }
                },
                handler
        );

        DisplayMetrics metrics = getResources().getDisplayMetrics();

        int width = metrics.widthPixels;
        int height = metrics.heightPixels;
        int density = metrics.densityDpi;

        imageReader = ImageReader.newInstance(
                width,
                height,
                PixelFormat.RGBA_8888,
                2
        );

        imageReader.setOnImageAvailableListener(
                imageListener,
                handler
        );

        virtualDisplay = projection.createVirtualDisplay(
                "ChessHelperScreen",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.getSurface(),
                null,
                handler
        );

        running = true;
        lastAnalysisTime = 0L;

        Log.d(TAG, "Screen capture started");
    }

    private Bitmap imageToBitmap(Image image) {
        Image.Plane[] planes = image.getPlanes();

        if (planes.length == 0) {
            return null;
        }

        Image.Plane plane = planes[0];
        ByteBuffer buffer = plane.getBuffer();

        int pixelStride = plane.getPixelStride();
        int rowStride = plane.getRowStride();

        int rowPadding =
                rowStride - pixelStride * image.getWidth();

        int bitmapWidth =
                image.getWidth() + rowPadding / pixelStride;

        Bitmap bitmap = Bitmap.createBitmap(
                bitmapWidth,
                image.getHeight(),
                Bitmap.Config.ARGB_8888
        );

        buffer.rewind();
        bitmap.copyPixelsFromBuffer(buffer);

        if (bitmapWidth != image.getWidth()) {
            Bitmap cropped = Bitmap.createBitmap(
                    bitmap,
                    0,
                    0,
                    image.getWidth(),
                    image.getHeight()
            );

            bitmap.recycle();
            return cropped;
        }

        return bitmap;
    }

    private Bitmap downscaleForAnalysis(Bitmap source) {
        int width = source.getWidth();
        int height = source.getHeight();
        int maxDimension = Math.max(width, height);

        if (maxDimension <= MAX_ANALYSIS_DIMENSION) {
            return source;
        }

        float scale =
                (float) MAX_ANALYSIS_DIMENSION / maxDimension;

        int newWidth = Math.max(1, Math.round(width * scale));
        int newHeight = Math.max(1, Math.round(height * scale));

        return Bitmap.createScaledBitmap(
                source,
                newWidth,
                newHeight,
                true
        );
    }

    private Notification createNotification() {
        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Chess Helper")
                .setContentText("Screen analysis is running")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true)
                .build();
    }

    private void createNotificationChannel() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Chess Helper Screen Capture",
                NotificationManager.IMPORTANCE_LOW
        );

        NotificationManager manager =
                getSystemService(NotificationManager.class);

        manager.createNotificationChannel(channel);
    }

    private void stopCapture() {
        if (!running && projection == null &&
                virtualDisplay == null && imageReader == null) {
            return;
        }

        running = false;
        detectionAnnounced.set(false);
        calibrationAnnounced.set(false);
        consecutiveDetections = 0;
        lastDetectionTime = 0L;
        if (imageReader != null) {
            imageReader.setOnImageAvailableListener(null, null);
        }

        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }

        if (imageReader != null) {
            imageReader.close();
            imageReader = null;
        }

        if (projection != null) {
            MediaProjection oldProjection = projection;
            projection = null;
            oldProjection.stop();
        }

        if (analysisExecutor != null) {
            analysisExecutor.shutdownNow();
            analysisExecutor = Executors.newSingleThreadExecutor();
        }

        processing.set(false);

        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        running = false;

        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }

        if (imageReader != null) {
            imageReader.close();
            imageReader = null;
        }

        if (projection != null) {
            MediaProjection oldProjection = projection;
            projection = null;
            oldProjection.stop();
        }

        if (analysisExecutor != null) {
            analysisExecutor.shutdownNow();
            analysisExecutor = null;
        }

        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
