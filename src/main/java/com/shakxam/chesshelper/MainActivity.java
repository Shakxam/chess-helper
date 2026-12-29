package com.shakxam.chesshelper;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.widget.Button;

public class MainActivity extends Activity {

    private static final int SCREEN_CAPTURE_REQUEST = 1001;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);

        Button button = new Button(this);
        button.setText("Start Chess Helper");

        button.setOnClickListener(v -> {
            MediaProjectionManager manager =
                    getSystemService(MediaProjectionManager.class);

            Intent captureIntent =
                    manager.createScreenCaptureIntent();

            startActivityForResult(
                    captureIntent,
                    SCREEN_CAPTURE_REQUEST
            );
        });

        setContentView(button);
    }

    @Override
    protected void onActivityResult(
            int requestCode,
            int resultCode,
            Intent data) {

        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == SCREEN_CAPTURE_REQUEST
                && resultCode == RESULT_OK
                && data != null) {

            Intent serviceIntent =
                    new Intent(this, CaptureService.class);

            serviceIntent.putExtra("code", resultCode);
            serviceIntent.putExtra("data", data);

            startForegroundService(serviceIntent);

            finish();
        }
    }
}
