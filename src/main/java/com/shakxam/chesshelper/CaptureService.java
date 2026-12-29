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

import java.nio.ByteBuffer;

public class CaptureService extends Service {

    private static final String TAG = "ChessHelper";
    private static final String CHANNEL_ID = "chess_helper_capture";

    private final Handler handler =
            new Handler(Looper.getMainLooper());

    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;

    private ChessBoardDetector detector;

    private boolean running = false;

    private final ImageReader.OnImageAvailableListener
            imageListener = reader -> {

        if (!running) {
            return;
        }

        Image image = reader.acquireLatestImage();

        if (image == null) {
            return;
        }

        try {

            Bitmap bitmap = imageToBitmap(image);

            if (bitmap == null) {
                return;
            }

            ChessBoardDetector.Board board =
                    detector.detect(bitmap);

            if (board != null) {

                Log.d(
                        TAG,
                        "Chessboard detected: " +
                                "left=" + board.left +
                                " top=" + board.top +
                                " size=" + board.size +
                                " square=" + board.squareSize()
                );

            }

            bitmap.recycle();

        } finally {
            image.close();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();

        createNotificationChannel();

        detector =
                new ChessBoardDetector();
    }

    @Override
    public int onStartCommand(
            Intent intent,
            int flags,
            int startId) {

        if (intent == null) {
            stopSelf();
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
                getSystemService(
                        MediaProjectionManager.class
                );

        int resultCode =
                intent.getIntExtra("code", 0);

        Intent data =
                intent.getParcelableExtra("data");

        if (data == null) {
            stopSelf();
            return;
        }

        projection =
                manager.getMediaProjection(
                        resultCode,
                        data
                );

        if (projection == null) {
            stopSelf();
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

        DisplayMetrics metrics =
                getResources().getDisplayMetrics();

        int width = metrics.widthPixels;
        int height = metrics.heightPixels;
        int density = metrics.densityDpi;

        imageReader =
                ImageReader.newInstance(
                        width,
                        height,
                        PixelFormat.RGBA_8888,
                        2
                );

        imageReader.setOnImageAvailableListener(
                imageListener,
                handler
        );

        virtualDisplay =
                projection.createVirtualDisplay(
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

        Log.d(TAG, "Screen capture started");
    }

    private Bitmap imageToBitmap(Image image) {

        Image.Plane[] planes =
                image.getPlanes();

        if (planes.length == 0) {
            return null;
        }

        Image.Plane plane = planes[0];

        ByteBuffer buffer =
                plane.getBuffer();

        int pixelStride =
                plane.getPixelStride();

        int rowStride =
                plane.getRowStride();

        int rowPadding =
                rowStride -
                        pixelStride * image.getWidth();

        int bitmapWidth =
                image.getWidth() +
                        rowPadding / pixelStride;

        Bitmap bitmap =
                Bitmap.createBitmap(
                        bitmapWidth,
                        image.getHeight(),
                        Bitmap.Config.ARGB_8888
                );

        buffer.rewind();

        bitmap.copyPixelsFromBuffer(buffer);

        if (bitmapWidth != image.getWidth()) {

            Bitmap cropped =
                    Bitmap.createBitmap(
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

    private Notification createNotification() {

        return new Notification.Builder(
                this,
                CHANNEL_ID
        )
                .setContentTitle("Chess Helper")
                .setContentText(
                        "Screen analysis is running"
                )
                .setSmallIcon(
                        android.R.drawable.ic_menu_view
                )
                .setOngoing(true)
                .build();
    }

    private void createNotificationChannel() {

        NotificationChannel channel =
                new NotificationChannel(
                        CHANNEL_ID,
                        "Chess Helper Screen Capture",
                        NotificationManager.IMPORTANCE_LOW
                );

        NotificationManager manager =
                getSystemService(
                        NotificationManager.class
                );

        manager.createNotificationChannel(channel);
    }

    private void stopCapture() {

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
            projection.stop();
            projection = null;
        }

        stopForeground(
                STOP_FOREGROUND_REMOVE
        );

        stopSelf();
    }

    @Override
    public void onDestroy() {

        stopCapture();

        handler.removeCallbacksAndMessages(null);

        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
