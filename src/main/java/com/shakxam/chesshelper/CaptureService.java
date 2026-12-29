package com.shakxam.chesshelper;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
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

public class CaptureService extends Service {

    private static final String CHANNEL_ID = "chess_helper_capture";
    private static final int NOTIFICATION_ID = 1;

    private final Handler handler =
            new Handler(Looper.getMainLooper());

    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;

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
            /*
             * Phase 1:
             *
             * We successfully received a screen frame.
             *
             * Later phases will process the Image here:
             *
             * Image
             *   ↓
             * Chessboard detection
             *   ↓
             * Piece recognition
             *   ↓
             * FEN
             *   ↓
             * Chess engine
             */
        } finally {
            image.close();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();

        createNotificationChannel();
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
                NOTIFICATION_ID,
                createNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        );

        MediaProjectionManager manager =
                getSystemService(MediaProjectionManager.class);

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

        /*
         * RGBA gives us pixel data that can later be
         * passed to the chess-board detector.
         */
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
    }

    private Notification createNotification() {

        return new Notification.Builder(
                this,
                CHANNEL_ID
        )
                .setContentTitle("Chess Helper")
                .setContentText("Screen analysis is running")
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

        stopForeground(STOP_FOREGROUND_REMOVE);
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
