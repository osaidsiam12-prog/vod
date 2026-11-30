package com.riwaq.vod;

import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.content.Context;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

public final class MainActivity extends AppCompatActivity {
    private ExoPlayer player;
    private PlayerView playerView;
    private EditText urlInput;
    private TextView status;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildScreen();
        String supplied = getIntent().getStringExtra("stream_url");
        if (supplied != null && !supplied.trim().isEmpty()) {
            urlInput.setText(supplied.trim());
            play(supplied.trim());
        }
    }

    private void buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(20), dp(18), dp(16));
        root.setBackgroundColor(0xFF10131D);

        TextView brand = new TextView(this);
        brand.setText("رِواق  |  مشغل الفيديو");
        brand.setTextColor(0xFFD8B77A);
        brand.setTextSize(22);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(brand, new LinearLayout.LayoutParams(-1, dp(54)));

        urlInput = new EditText(this);
        urlInput.setSingleLine(true);
        urlInput.setHint("ألصق رابط MP4 أو HLS المصرح به");
        urlInput.setHintTextColor(0xFF9AA3B2);
        urlInput.setTextColor(0xFFFFFFFF);
        urlInput.setTextSize(14);
        urlInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        root.addView(urlInput, new LinearLayout.LayoutParams(-1, dp(56)));

        Button playButton = new Button(this);
        playButton.setText("تشغيل");
        playButton.setOnClickListener(v -> play(urlInput.getText().toString().trim()));
        root.addView(playButton, new LinearLayout.LayoutParams(-1, dp(52)));
        urlInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO) {
                play(urlInput.getText().toString().trim());
                return true;
            }
            return false;
        });

        status = new TextView(this);
        status.setText("جاهز — أدخل رابط بث مباشر تملك حق استخدامه");
        status.setTextColor(0xFFB8C0CE);
        status.setTextSize(12);
        status.setPadding(0, dp(8), 0, dp(8));
        root.addView(status, new LinearLayout.LayoutParams(-1, dp(42)));

        playerView = new PlayerView(this);
        playerView.setUseController(true);
        playerView.setControllerAutoShow(true);
        playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        playerView.setFocusable(true);
        playerView.setFocusableInTouchMode(true);
        LinearLayout.LayoutParams videoParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        root.addView(playerView, videoParams);

        setContentView(root);
        playButton.setFocusable(true);
        urlInput.setFocusable(true);
    }

    private void play(String raw) {
        if (raw.isEmpty()) {
            status.setText("أدخل رابط الفيديو أولاً");
            return;
        }
        Uri uri = Uri.parse(raw);
        String scheme = uri.getScheme();
        if (!("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) || uri.getHost() == null) {
            status.setText("رابط غير صالح: استخدم عنوان HTTP أو HTTPS مباشر");
            return;
        }
        hideKeyboard();
        releasePlayer();
        player = new ExoPlayer.Builder(this).build();
        playerView.setPlayer(player);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_BUFFERING) status.setText("جارٍ تحميل البث…");
                else if (state == Player.STATE_READY) status.setText("الفيديو جاهز للتشغيل");
                else if (state == Player.STATE_ENDED) status.setText("انتهى الفيديو");
            }
            @Override public void onPlayerError(PlaybackException error) {
                status.setText("تعذر التشغيل: " + PlaybackException.getErrorCodeName(error.errorCode));
                Toast.makeText(MainActivity.this, "تحقق من صلاحية الرابط وتوافق صيغة البث", Toast.LENGTH_LONG).show();
            }
        });
        player.setMediaItem(MediaItem.fromUri(uri));
        player.prepare();
        player.play();
        status.setText("جارٍ الاتصال بالمصدر…");
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(urlInput.getWindowToken(), 0);
        } catch (Exception ignored) { }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void releasePlayer() {
        if (player != null) {
            playerView.setPlayer(null);
            player.release();
            player = null;
        }
    }

    @Override protected void onStop() {
        super.onStop();
        releasePlayer();
    }

    @Override protected void onDestroy() {
        releasePlayer();
        super.onDestroy();
    }
}
