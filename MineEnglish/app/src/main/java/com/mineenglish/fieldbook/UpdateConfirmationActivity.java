package com.mineenglish.fieldbook;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

public final class UpdateConfirmationActivity extends Activity {
    @SuppressWarnings("deprecation")
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent confirmation = getIntent().getParcelableExtra(AppUpdates.CONFIRM_INTENT);
        if (confirmation != null) {
            try {
                startActivity(confirmation);
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                Toast.makeText(this, "无法打开系统安装界面，请返回应用重试。", Toast.LENGTH_LONG).show();
            }
        }
        finish();
    }
}
