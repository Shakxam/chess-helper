package com.shakxam.chesshelper;

import android.app.*;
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
import android.speech.tts.TextToSpeech;
import android.util.DisplayMetrics;

public class CaptureService extends Service {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private TextToSpeech voice;

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        NotificationChannel channel = new NotificationChannel(
                "capture", "Screen capture", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Notification note = new Notification.Builder(this, "capture")
                .setContentTitle("Chess Helper is viewing your screen")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .build();
        startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);

        MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
        projection = m.getMediaProjection(intent.getIntExtra("code", 0),
                (Intent) intent.getParcelableExtra("data"));
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { stopSelf(); }
        }, handler);

        DisplayMetrics s = getResources().getDisplayMetrics();
        reader = ImageReader.newInstance(s.widthPixels, s.heightPixels,
                PixelFormat.RGBA_8888, 2);
        display = projection.createVirtualDisplay("chess", s.widthPixels,
                s.heightPixels, s.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.getSurface(), null, handler);

        voice = new TextToSpeech(this, status -> { });
        handler.postDelayed(this::check, 5000);
        return START_NOT_STICKY;
    }

    private void check() {
        Image image = reader.acquireLatestImage();
        String message = image == null ? "I could not capture the screen"
                : "Screen captured successfully";
        if (image != null) image.close();
        voice.speak(message, TextToSpeech.QUEUE_FLUSH, null, "test");
        handler.postDelayed(this::stopSelf, 4000);
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (display != null) display.release();
        if (projection != null) projection.stop();
        if (reader != null) reader.close();
        if (voice != null) voice.shutdown();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
