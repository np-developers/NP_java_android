package com.example.npjava;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.splashscreen.SplashScreen;

public class SplashActivity extends AppCompatActivity {

    private String fullText = "NP developer";
    private int index = 0;
    private long delay = 80;
    private Handler handler = new Handler(Looper.getMainLooper());
    private boolean showCursor = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // Standard SplashScreen API call
        SplashScreen.installSplashScreen(this);

        super.onCreate(savedInstanceState);
        
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);

        setContentView(R.layout.activity_splash);

        TextView tvTyping = findViewById(R.id.tvTyping);
        startTyping(tvTyping);
        startCursorBlink(tvTyping);
    }

    private void startTyping(TextView tv) {
        if (index <= fullText.length()) {
            String currentText = fullText.substring(0, index);
            tv.setText(currentText + (showCursor ? "|" : " "));
            index++;
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    startTyping(tv);
                }
            }, delay);
        } else {
            startActivity(new Intent(SplashActivity.this, MainActivity.class));
            finish();
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        }
    }

    private void startCursorBlink(TextView tv) {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                showCursor = !showCursor;
                if (index <= fullText.length()) {
                    String currentText = fullText.substring(0, Math.min(index, fullText.length()));
                    tv.setText(currentText + (showCursor ? "|" : " "));
                } else {
                    tv.setText(fullText + (showCursor ? "|" : " "));
                }
                handler.postDelayed(this, 300);
            }
        }, 300);
    }
}
