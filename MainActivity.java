package com.shakxam.chesshelper;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.widget.Button;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Button button = new Button(this);
        button.setText("Start screen share test");
        button.setOnClickListener(v -> {
            MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
            startActivityForResult(m.createScreenCaptureIntent(), 1);
        });
        setContentView(button);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == 1 && result == RESULT_OK) {
            Intent i = new Intent(this, CaptureService.class);
            i.putExtra("code", result);
            i.putExtra("data", data);
            startForegroundService(i);
        }
    }
}
