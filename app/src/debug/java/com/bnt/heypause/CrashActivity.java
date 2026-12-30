package com.bnt.heypause;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;

/** Debug builds only. Shows the last crash with a Copy button. */
public class CrashActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_crash);

        String crash = CrashStore.read(this);
        TextView crashText = findViewById(R.id.crashText);
        crashText.setText(crash);

        findViewById(R.id.copyButton).setOnClickListener(view -> {
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            clipboard.setPrimaryClip(ClipData.newPlainText("HeyPause crash", crash));
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
        });

        // The crash is kept until this is tapped, so it cannot be lost by accident.
        findViewById(R.id.deleteButton).setOnClickListener(view -> {
            CrashStore.clear(this);
            finish();
        });
    }
}
