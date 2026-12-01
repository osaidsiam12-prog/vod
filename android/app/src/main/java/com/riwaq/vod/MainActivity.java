package com.riwaq.vod;

import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.graphics.drawable.GradientDrawable;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.EditText;
import android.widget.AutoCompleteTextView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.SeekBar;
import androidx.appcompat.app.AlertDialog;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends AppCompatActivity {
    private static final String CATALOG_URL =
        "https://raw.githubusercontent.com/osaidsiam12-prog/vod/main/catalog.json";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService posterIo = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> posterCache = new LruCache<String, Bitmap>(8 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getAllocationByteCount() / 1024);
        }
    };
    private final List<JSONObject> allItems = new ArrayList<>();
    private LinearLayout root;
    private AutoCompleteTextView searchInput;
    private String sortMode = "latest";
    private TextView status;
    private LinearLayout resultsContainer;
    private LinearLayout navigationPanel;
    private Button activeNavButton;
    private String activeFilter = "all";
    private JSONObject selectedItem;
    private JSONObject playingItem;
    private String lastFocusedItemId = "";
    private String lastSearchQuery = "";
    private LibVLC libVLC;
    private MediaPlayer player;
    private VLCVideoLayout playerView;
    private FrameLayout playerContainer;
    private FrameLayout playerControlsOverlay;
    private LinearLayout detailsRoot;
    private FrameLayout fullscreenRoot;
    private Button fullscreenButton;
    private Button fullscreenExitButton;
    private boolean playerFullscreen = false;
    private int previousSystemUiVisibility = 0;
    private Button vlcToggleButton;
    private SeekBar playerSeekBar;
    private TextView playerTimeLabel;
    private final Runnable progressUpdater = new Runnable() {
        @Override public void run() {
            updatePlaybackProgress();
            if (player != null && player.isPlaying()) main.postDelayed(this, 750);
        }
    };
    private final Runnable progressSaver = new Runnable() {
        @Override public void run() {
            savePlaybackProgress();
            if (player != null && player.isPlaying()) main.postDelayed(this, 5000);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        showLoading();
        loadCatalog();
    }

    private void loadCatalog() {
        showLoading();
        io.execute(() -> {
            try {
                boolean cloudConfigured = !BuildConfig.SUPABASE_URL.isEmpty()
                    && !BuildConfig.SUPABASE_ANON_KEY.isEmpty();
                JSONArray items;
                if (cloudConfigured) {
                    String endpoint = BuildConfig.SUPABASE_URL.replaceAll("/+$", "")
                        + "/rest/v1/published_catalog?select=data";
                    JSONArray rows = new JSONArray(fetchCatalogPayload(endpoint, true));
                    items = new JSONArray();
                    for (int i = 0; i < rows.length(); i++) {
                        JSONObject row = rows.optJSONObject(i);
                        JSONObject data = row == null ? null : row.optJSONObject("data");
                        if (data != null) items.put(data);
                    }
                    if (items.length() == 0) {
                        throw new IllegalStateException("الكتالوج السحابي لا يحتوي عناصر منشورة");
                    }
                } else {
                    // Static catalog is a deliberate offline/development mode only.
                    JSONObject document = new JSONObject(fetchCatalogPayload(CATALOG_URL, false));
                    if (document.optInt("schema_version", -1) != 2) {
                        throw new IllegalStateException("إصدار بنية الكتالوج غير مدعوم");
                    }
                    items = document.optJSONArray("items");
                }
                if (items == null) throw new IllegalStateException("قائمة المحتوى غير موجودة");
                List<JSONObject> parsed = new ArrayList<>();
                for (int i = 0; i < items.length(); i++) {
                    JSONObject item = items.optJSONObject(i);
                    if (item != null && item.has("title") && item.has("type")) parsed.add(item);
                }
                main.post(() -> {
                    allItems.clear();
                    allItems.addAll(parsed);
                    showLibrary();
                });
            } catch (Exception error) {
                String message = error.getMessage() == null ? "تعذر تحميل المكتبة" : error.getMessage();
                main.post(() -> showLoadError(message));
            }
        });
    }

    private String fetchCatalogPayload(String targetUrl, boolean supabase) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(targetUrl).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("Accept", "application/json");
            if (supabase) {
                // Publishable keys are not JWTs: send them as apikey only.
                connection.setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY);
            }
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) throw new IllegalStateException("HTTP " + code);
            StringBuilder body = new StringBuilder();
            try (InputStream input = connection.getInputStream();
                 BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) body.append(line);
            }
            return body.toString();
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void showLoading() {
        root = baseLayout();
        TextView title = heading("رِواق");
        root.addView(title, matchWrap());
        TextView loading = body("جارٍ تحميل مكتبة الأفلام والمسلسلات والأنمي…");
        root.addView(loading, matchWrap());
        setContentView(root);
    }

    private void showLoadError(String message) {
        root = baseLayout();
        root.addView(heading("رِواق"), matchWrap());
        root.addView(body("لم نتمكن من تحميل المكتبة.\n" + message), matchWrap());
        Button retry = actionButton("إعادة المحاولة");
        retry.setOnClickListener(v -> loadCatalog());
        root.addView(retry, matchWrap());
        setContentView(root);
    }

    private void showLibrary() {
        selectedItem = null;
        releasePlayer();
        root = baseLayout();
        root.setPadding(dp(10), dp(10), dp(10), dp(10));

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.HORIZONTAL);
        shell.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.addView(shell, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout navigation = new LinearLayout(this);
        navigation.setOrientation(LinearLayout.VERTICAL);
        navigationPanel = navigation;
        navigation.setPadding(dp(8), dp(12), dp(8), dp(12));
        navigation.setBackground(cardBackground(false));
        navigation.setFocusable(false);
        shell.addView(navigation, new LinearLayout.LayoutParams(dp(116), -1));

        TextView brand = heading("رِواق");
        brand.setTextSize(22);
        brand.setGravity(Gravity.CENTER);
        navigation.addView(brand, matchWrap());
        TextView navCaption = body("المكتبة");
        navCaption.setTextSize(11);
        navCaption.setGravity(Gravity.CENTER);
        navCaption.setTextColor(0xFF9AA3B2);
        navigation.addView(navCaption, matchWrap());

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12), dp(4), dp(4), dp(4));
        shell.addView(content, new LinearLayout.LayoutParams(0, -1, 1f));

        searchInput = new AutoCompleteTextView(this);
        searchInput.setSingleLine(true);
        searchInput.setTextColor(0xFFFFFFFF);
        searchInput.setHintTextColor(0xFF9AA3B2);
        searchInput.setHint("ابحث عن فيلم أو مسلسل أو أنمي");
        searchInput.setTextSize(16);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setThreshold(1);
        searchInput.setDropDownBackgroundDrawable(filterBackground(false));
        searchInput.setPadding(dp(14), dp(8), dp(14), dp(8));
        searchInput.setBackground(filterBackground(false));
        content.addView(searchInput, matchWrap());

        LinearLayout sortRow = new LinearLayout(this);
        sortRow.setOrientation(LinearLayout.HORIZONTAL);
        Button latestSort = actionButton("الأحدث");
        Button popularSort = actionButton("الأكثر مشاهدة");
        latestSort.setBackground(filterBackground(true));
        popularSort.setBackground(filterBackground(false));
        latestSort.setOnClickListener(v -> { sortMode = "latest"; latestSort.setBackground(filterBackground(true)); popularSort.setBackground(filterBackground(false)); renderItems(resultsContainer); });
        popularSort.setOnClickListener(v -> { sortMode = "popular"; latestSort.setBackground(filterBackground(false)); popularSort.setBackground(filterBackground(true)); renderItems(resultsContainer); });
        sortRow.addView(latestSort, new LinearLayout.LayoutParams(0, dp(44), 1f));
        sortRow.addView(popularSort, new LinearLayout.LayoutParams(0, dp(44), 1f));
        content.addView(sortRow, matchWrap());

        addNavItem(navigation, "الرئيسية", "all");
        addNavItem(navigation, "الأفلام", "movie");
        addNavItem(navigation, "المسلسلات", "series");
        addNavItem(navigation, "الأنمي", "anime");
        addNavItem(navigation, "الحلقات", "episode");
        addNavItem(navigation, "قائمتي", "favorites");
        addNavItem(navigation, "تابع المشاهدة", "continue");

        status = body("");
        content.addView(status, matchWrap());

        ScrollView scroll = new ScrollView(this);
        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        results.setPadding(0, dp(4), 0, dp(24));
        scroll.setFillViewport(false);
        scroll.setSmoothScrollingEnabled(true);
        scroll.setFocusable(false);
        scroll.addView(results);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        resultsContainer = results;

        refreshSearchSuggestions();
        if (!lastSearchQuery.isEmpty()) searchInput.setText(lastSearchQuery);
        searchInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { renderItems(resultsContainer); }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });
        renderItems(results);
        setContentView(root);
        root.post(() -> {
            View restore = lastFocusedItemId.isEmpty() ? null : results.findViewWithTag(lastFocusedItemId);
            if (restore != null && restore.isFocusable()) restore.requestFocus();
            else if (navigation.getChildCount() > 2) navigation.getChildAt(2).requestFocus();
        });
    }

    private void addNavItem(LinearLayout navigation, String label, String value) {
        Button button = actionButton(label);
        button.setTextSize(13);
        button.setMinHeight(dp(46));
        button.setPadding(dp(4), dp(4), dp(4), dp(4));
        button.setBackground(filterBackground(activeFilter.equals(value)));
        button.setOnFocusChangeListener((v, focused) -> {
            button.setBackground(filterBackground(focused || activeFilter.equals(value)));
            button.animate().scaleX(focused ? 1.045f : 1f).scaleY(focused ? 1.045f : 1f).setDuration(110).start();
        });
        if (activeFilter.equals(value)) activeNavButton = button;
        button.setOnClickListener(v -> {
            activeFilter = value;
            activeNavButton = button;
            for (int i = 2; i < navigation.getChildCount(); i++) {
                View child = navigation.getChildAt(i);
                if (child instanceof Button) {
                    Button nav = (Button) child;
                    nav.setBackground(filterBackground(nav == button));
                }
            }
            if (resultsContainer != null) {
                renderItems(resultsContainer);
                resultsContainer.post(() -> focusFirstContentView(resultsContainer));
            }
        });
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(5);
        navigation.addView(button, params);
    }

    private boolean isDescendantOf(View child, View parent) {
        View current = child;
        while (current != null) {
            if (current == parent) return true;
            if (!(current.getParent() instanceof View)) return false;
            current = (View) current.getParent();
        }
        return false;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            View focused = getCurrentFocus();
            int key = event.getKeyCode();
            if (key == KeyEvent.KEYCODE_DPAD_LEFT && navigationPanel != null &&
                    isDescendantOf(focused, navigationPanel)) {
                if (searchInput != null) searchInput.requestFocus();
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_RIGHT && navigationPanel != null &&
                    focused != null && !isDescendantOf(focused, navigationPanel) &&
                    !isDescendantOf(focused, resultsContainer) && activeNavButton != null) {
                activeNavButton.requestFocus();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void focusFirstContentView(View view) {
        if (view == null) return;
        if (view.isFocusable() && view.isEnabled() && view.getVisibility() == View.VISIBLE) {
            view.requestFocus();
            return;
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child.isFocusable() && child.isEnabled() && child.getVisibility() == View.VISIBLE) {
                    child.requestFocus();
                    return;
                }
                if (child instanceof android.view.ViewGroup) {
                    View focused = findFocusableDescendant((android.view.ViewGroup) child);
                    if (focused != null) {
                        focused.requestFocus();
                        return;
                    }
                }
            }
        }
    }

    private View findFocusableDescendant(android.view.ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.isFocusable() && child.isEnabled() && child.getVisibility() == View.VISIBLE) return child;
            if (child instanceof android.view.ViewGroup) {
                View nested = findFocusableDescendant((android.view.ViewGroup) child);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private void refreshSearchSuggestions() {
        if (searchInput == null) return;
        List<String> suggestions = new ArrayList<>();
        for (JSONObject item : allItems) {
            String title = item.optString("title", "");
            String original = item.optString("original_title", "");
            if (!title.isEmpty() && !suggestions.contains(title)) suggestions.add(title);
            if (!original.isEmpty() && !suggestions.contains(original)) suggestions.add(original);
        }
        searchInput.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_dropdown_item_1line, suggestions));
    }

    private boolean isFavorite(JSONObject item) {
        String id = item.optString("id", "").trim();
        return !id.isEmpty() && getSharedPreferences("riwaq_library", MODE_PRIVATE)
            .getStringSet("favorites", Collections.emptySet()).contains(id);
    }

    private void setFavorite(JSONObject item, boolean favorite) {
        String id = item.optString("id", "").trim();
        if (id.isEmpty()) return;
        android.content.SharedPreferences prefs = getSharedPreferences("riwaq_library", MODE_PRIVATE);
        java.util.Set<String> saved = new java.util.HashSet<>(prefs.getStringSet("favorites", Collections.emptySet()));
        if (favorite) saved.add(id); else saved.remove(id);
        prefs.edit().putStringSet("favorites", saved).apply();
    }

    private int playCount(JSONObject item) {
        return getSharedPreferences("riwaq_usage", MODE_PRIVATE)
            .getInt("play_count_" + item.optString("id", ""), 0);
    }

    private void sortItems(List<JSONObject> items) {
        Collections.sort(items, (left, right) -> {
            if ("popular".equals(sortMode)) {
                int popularity = Integer.compare(playCount(right), playCount(left));
                if (popularity != 0) return popularity;
            }
            String leftDate = left.optString("release_date", left.optString("year", "0"));
            String rightDate = right.optString("release_date", right.optString("year", "0"));
            int byDate = rightDate.compareTo(leftDate);
            if (byDate != 0) return byDate;
            return left.optString("title", "").compareToIgnoreCase(right.optString("title", ""));
        });
    }

    private void renderItems(LinearLayout results) {
        results.removeAllViews();
        String query = searchInput == null ? "" : searchInput.getText().toString().trim().toLowerCase(new Locale("ar"));
        if (!query.isEmpty()) {
            int shown = 0;
            List<JSONObject> searchMatches = new ArrayList<>();
            List<JSONObject> continueItems = "continue".equals(activeFilter) ? getContinueWatchingItems() : Collections.emptyList();
            for (JSONObject item : allItems) {
                if ("favorites".equals(activeFilter) && !isFavorite(item)) continue;
                if ("continue".equals(activeFilter) && !continueItems.contains(item)) continue;
                String title = item.optString("title", "بدون عنوان");
                String original = item.optString("original_title", "");
                String searchable = (title + " " + original + " " +
                    item.optString("synopsis", "") + " " + typeArabic(item.optString("type", "")) + " " +
                    item.optString("year", "") + " " + join(item.optJSONArray("genres")) + " " +
                    join(item.optJSONArray("country")) + " " + item.optString("source_name", ""))
                    .toLowerCase(new Locale("ar"));
                if (!searchable.contains(query)) continue;
                searchMatches.add(item);
            }
            sortItems(searchMatches);
            for (JSONObject item : searchMatches) {
                results.addView(itemCard(item), matchWrap());
                shown++;
            }
            status.setText("نتائج البحث: " + shown);
            if (shown == 0) results.addView(body("لا توجد نتائج مطابقة."), matchWrap());
            return;
        }

        if ("continue".equals(activeFilter)) {
            List<JSONObject> savedItems = getContinueWatchingItems();
            for (JSONObject item : savedItems) {
                long position = playbackPrefs().getLong("position_ms_" + item.optString("id", ""), 0L);
                long duration = playbackPrefs().getLong("duration_ms_" + item.optString("id", ""), 0L);
                results.addView(itemCard(item), matchWrap());
                results.addView(body("متابعة من " + formatPlaybackTime(position) +
                    (duration > 0 ? " من " + formatPlaybackTime(duration) : "")), matchWrap());
            }
            status.setText("تابع المشاهدة: " + savedItems.size() + " عنصر");
            if (savedItems.isEmpty()) results.addView(body("ستظهر هنا الأعمال التي بدأت تشغيلها ويمكن استكمالها لاحقًا."), matchWrap());
            return;
        }

        if ("favorites".equals(activeFilter)) {
            List<JSONObject> savedItems = new ArrayList<>();
            for (JSONObject item : allItems) if (isFavorite(item)) savedItems.add(item);
            sortItems(savedItems);
            for (JSONObject item : savedItems) results.addView(itemCard(item), matchWrap());
            status.setText("قائمتي: " + savedItems.size() + " عنصر");
            if (savedItems.isEmpty()) results.addView(body("لم تضف أي أعمال إلى قائمتك بعد. افتح تفاصيل أي عمل واضغط «إضافة إلى قائمتي»."), matchWrap());
            return;
        }

        JSONObject featured = null;
        for (JSONObject item : allItems) {
            if ("movie".equals(item.optString("type")) || "series".equals(item.optString("type"))) {
                featured = item;
                break;
            }
        }
        if (featured != null && "all".equals(activeFilter)) {
            final JSONObject featuredItem = featured;
            LinearLayout hero = new LinearLayout(this);
            hero.setOrientation(LinearLayout.VERTICAL);
            hero.setPadding(dp(20), dp(18), dp(20), dp(18));
            hero.setBackground(cardBackground(false));
            hero.setFocusable(true);
            hero.setClickable(true);
            TextView eyebrow = body("اختيار رِواق");
            eyebrow.setTextColor(0xFFD8B77A);
            eyebrow.setTypeface(null, Typeface.BOLD);
            hero.addView(eyebrow, matchWrap());
            TextView heroTitle = heading(featuredItem.optString("title", "اكتشف محتوى جديد"));
            hero.addView(heroTitle, matchWrap());
            TextView heroSummary = body(featuredItem.optString("synopsis", "تصفح مكتبتك العربية واكتشف أعمالًا جديدة."));
            heroSummary.setMaxLines(2);
            hero.addView(heroSummary, matchWrap());
            TextView heroHint = body("اضغط OK لعرض التفاصيل");
            hero.addView(heroHint, matchWrap());
            hero.setOnClickListener(v -> showDetails(featuredItem));
            hero.setOnFocusChangeListener((v, focused) -> {
                hero.setBackground(cardBackground(focused));
                hero.animate().scaleX(focused ? 1.015f : 1f).scaleY(focused ? 1.015f : 1f).setDuration(120).start();
            });
            LinearLayout.LayoutParams heroParams = matchWrap();
            heroParams.bottomMargin = dp(18);
            results.addView(hero, heroParams);
        }

        int total = 0;
        if ("all".equals(activeFilter) || "movie".equals(activeFilter)) total += addShelf(results, "أحدث الأفلام", "movie");
        if ("all".equals(activeFilter) || "series".equals(activeFilter)) total += addShelf(results, "المسلسلات", "series");
        if ("all".equals(activeFilter) || "anime".equals(activeFilter)) total += addShelf(results, "عالم الأنمي", "anime");
        if ("all".equals(activeFilter) || "episode".equals(activeFilter)) total += addShelf(results, "الحلقات", "episode");
        status.setText("محتوى المكتبة: " + total + " عنصر");
        if (total == 0) results.addView(body("لا يوجد محتوى في هذا القسم حاليًا."), matchWrap());
    }

    private int addShelf(LinearLayout parent, String title, String filter) {
        List<JSONObject> matches = new ArrayList<>();
        for (JSONObject item : allItems) {
            String type = item.optString("type", "");
            boolean include = "anime".equals(filter) ? hasGenre(item, "أنمي") : filter.equals(type);
            if (include) matches.add(item);
        }
        if (matches.isEmpty()) return 0;
        sortItems(matches);

        TextView label = heading(title);
        label.setTextSize(19);
        LinearLayout.LayoutParams labelParams = matchWrap();
        labelParams.topMargin = dp(8);
        labelParams.bottomMargin = dp(4);
        parent.addView(label, labelParams);

        HorizontalScrollView rail = new HorizontalScrollView(this);
        rail.setHorizontalScrollBarEnabled(false);
        rail.setFillViewport(false);
        rail.setFocusable(false);
        rail.setSmoothScrollingEnabled(true);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (JSONObject item : matches) row.addView(shelfCard(item));
        rail.addView(row);
        LinearLayout.LayoutParams railParams = matchWrap();
        railParams.bottomMargin = dp(14);
        parent.addView(rail, railParams);
        return matches.size();
    }

    private View shelfCard(JSONObject item) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setPadding(dp(8), dp(8), dp(8), dp(8));
        card.setBackground(cardBackground(false));
        card.setFocusable(true);
        card.setFocusableInTouchMode(false);
        card.setClickable(true);
        card.setTag(item.optString("id", ""));

        String title = item.optString("title", "بدون عنوان");
        String type = item.optString("type", "");
        int seed = Math.abs(title.hashCode());
        int[] palettes = new int[] {
            0xFF263B59, 0xFF49314F, 0xFF234B49, 0xFF59402C,
            0xFF303B50, 0xFF4B3434, 0xFF34465B, 0xFF51452D
        };
        int topColor = palettes[seed % palettes.length];
        int bottomColor = palettes[(seed / 7) % palettes.length];
        GradientDrawable cover = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR, new int[] {topColor, bottomColor, 0xFF151B29});
        cover.setCornerRadius(dp(9));
        cover.setStroke(dp(1), 0xFF66758B);

        FrameLayout posterFrame = new FrameLayout(this);
        posterFrame.setBackground(cover);
        posterFrame.setClipToOutline(true);
        ImageView posterImage = new ImageView(this);
        posterImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        posterImage.setBackground(cover);
        posterFrame.addView(posterImage, new FrameLayout.LayoutParams(-1, -1));
        String posterUrl = item.optString("poster", "");
        bindPoster(posterImage, posterUrl);

        LinearLayout posterOverlay = new LinearLayout(this);
        posterOverlay.setOrientation(LinearLayout.VERTICAL);
        posterOverlay.setGravity(Gravity.CENTER);
        posterOverlay.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable overlay = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] {0x66101820, 0x22101820, 0xCC101820});
        overlay.setCornerRadius(dp(9));
        posterOverlay.setBackground(overlay);
        TextView logo = body("رِواق  •  " + typeArabic(type));
        logo.setTextColor(0xFFFFE0A1);
        logo.setTextSize(10);
        logo.setGravity(Gravity.CENTER);
        logo.setTypeface(null, Typeface.BOLD);
        posterOverlay.addView(logo, matchWrap());
        TextView posterTitle = heading(title);
        posterTitle.setTextColor(0xFFFFFFFF);
        posterTitle.setTextSize(15);
        posterTitle.setGravity(Gravity.CENTER);
        posterTitle.setMaxLines(4);
        posterOverlay.addView(posterTitle, new LinearLayout.LayoutParams(-1, 0, 1f));
        TextView year = body(item.has("year") ? item.optString("year") : "اكتشف الآن");
        year.setTextSize(11);
        year.setTextColor(0xFFFFFFFF);
        year.setGravity(Gravity.CENTER);
        posterOverlay.addView(year, matchWrap());
        posterFrame.addView(posterOverlay, new FrameLayout.LayoutParams(-1, -1));

        card.addView(posterFrame, new LinearLayout.LayoutParams(-1, dp(148)));
        TextView name = body(title);
        name.setTextSize(12);
        name.setTypeface(null, Typeface.BOLD);
        name.setMaxLines(1);
        name.setGravity(Gravity.CENTER);
        card.addView(name, matchWrap());
        TextView meta = body(typeArabic(type) + "  •  التفاصيل");
        meta.setTextSize(10);
        meta.setTextColor(0xFFB8C1D0);
        meta.setGravity(Gravity.CENTER);
        card.addView(meta, matchWrap());

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(158), dp(218));
        params.setMargins(0, 0, dp(10), dp(4));
        card.setLayoutParams(params);
        card.setOnClickListener(v -> { lastFocusedItemId = item.optString("id", ""); showDetails(item); });
        card.setOnFocusChangeListener((v, focused) -> {
            if (focused) lastFocusedItemId = item.optString("id", "");
            card.setBackground(cardBackground(focused));
            card.animate().scaleX(focused ? 1.055f : 1f).scaleY(focused ? 1.055f : 1f).setDuration(120).start();
            if (focused) card.post(() -> card.requestRectangleOnScreen(
                new android.graphics.Rect(0, 0, card.getWidth(), card.getHeight()), true));
        });
        return card;
    }

    private void bindPoster(ImageView image, String rawUrl) {
        if (image == null) return;
        String url = rawUrl == null ? "" : rawUrl.trim();
        image.setTag(url);
        if (url.isEmpty() || !url.startsWith("https://")) return;
        Bitmap cached = posterCache.get(url);
        if (cached != null) {
            image.setImageBitmap(cached);
            return;
        }
        posterIo.execute(() -> {
            HttpURLConnection connection = null;
            Bitmap bitmap = null;
            try {
                connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(10000);
                connection.setInstanceFollowRedirects(true);
                connection.setRequestProperty("User-Agent", "Riwaq-Android/1.0");
                if (connection.getResponseCode() == HttpURLConnection.HTTP_OK) {
                    int contentLength = connection.getContentLength();
                    if (contentLength <= 0 || contentLength <= 8 * 1024 * 1024) {
                        try (InputStream input = connection.getInputStream();
                             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                            byte[] buffer = new byte[8192];
                            int total = 0;
                            int count;
                            while ((count = input.read(buffer)) != -1) {
                                total += count;
                                if (total > 8 * 1024 * 1024) break;
                                output.write(buffer, 0, count);
                            }
                            if (total <= 8 * 1024 * 1024 && total > 0) {
                                byte[] bytes = output.toByteArray();
                                BitmapFactory.Options bounds = new BitmapFactory.Options();
                                bounds.inJustDecodeBounds = true;
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                                BitmapFactory.Options decode = new BitmapFactory.Options();
                                decode.inSampleSize = 1;
                                while (bounds.outWidth / decode.inSampleSize > 720 ||
                                       bounds.outHeight / decode.inSampleSize > 1000) {
                                    decode.inSampleSize *= 2;
                                }
                                bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, decode);
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
                // Keep the designed fallback cover when a poster is unavailable.
            } finally {
                if (connection != null) connection.disconnect();
            }
            if (bitmap != null) {
                posterCache.put(url, bitmap);
                Bitmap result = bitmap;
                main.post(() -> {
                    if (url.equals(image.getTag())) image.setImageBitmap(result);
                });
            }
        });
    }

    private View itemCard(JSONObject item) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(cardBackground(false));
        card.setFocusable(true);
        card.setFocusableInTouchMode(false);
        card.setMinimumHeight(dp(118));
        card.setClickable(true);
        card.setTag(item.optString("id", ""));
        String type = item.optString("type", "");
        String kind = "movie".equals(type) ? "فيلم" : ("episode".equals(type) ? "حلقة" : "مسلسل");
        String year = item.has("year") ? " • " + item.optString("year") : "";
        String displayTitle = "episode".equals(type) && !item.optString("original_title", "").isEmpty()
            ? item.optString("original_title") : item.optString("title", "بدون عنوان");
        TextView title = body(displayTitle);
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(0xFFD8B77A);
        card.addView(title, matchWrap());
        card.addView(body(kind + year), matchWrap());
        String synopsis = item.optString("synopsis", "");
        if (!synopsis.isEmpty()) card.addView(body(synopsis), matchWrap());
        boolean directPlayable = item.optBoolean("stream_authorized", false) &&
            isDirectHttpUrl(item.optString("stream_url", ""));
        boolean cloudPlayable = "episode".equals(type) && item.optBoolean("stream_authorized", false)
            && !BuildConfig.MEDIA_GATEWAY_URL.isEmpty();
        boolean playable = directPlayable || cloudPlayable;
        card.addView(body(cloudPlayable ? "متاح بعد تسجيل الدخول" : (playable ? "متاح للتشغيل" : "معلومات العمل فقط — لا يوجد رابط تشغيل معتمد")), matchWrap());
        card.setOnClickListener(v -> { lastFocusedItemId = item.optString("id", ""); showDetails(item); });
        card.setOnFocusChangeListener((v, focused) -> {
            if (focused) lastFocusedItemId = item.optString("id", "");
            card.setBackground(cardBackground(focused));
            card.animate().scaleX(focused ? 1.035f : 1f).scaleY(focused ? 1.035f : 1f)
                .setDuration(120).start();
            if (focused) card.post(() -> card.requestRectangleOnScreen(
                new android.graphics.Rect(0, 0, card.getWidth(), card.getHeight()), true));
        });
        LinearLayout.LayoutParams params = matchWrap();
        params.bottomMargin = dp(9);
        card.setLayoutParams(params);
        return card;
    }

    private void showDetails(JSONObject item) {
        selectedItem = item;
        lastFocusedItemId = item.optString("id", lastFocusedItemId);
        if (searchInput != null) lastSearchQuery = searchInput.getText().toString();
        releasePlayer();
        root = baseLayout();

        JSONObject parentSeries = findParentSeries(item);
        Button back = actionButton(parentSeries != null ? "العودة إلى المسلسل" : "رجوع إلى المكتبة");
        back.setOnClickListener(v -> {
            if (parentSeries != null) showDetails(parentSeries);
            else { selectedItem = null; showLibrary(); }
        });
        root.addView(back, matchWrap());

        // Keep the video surface outside the scrolling metadata so it remains visible.
        detailsRoot = root;
        playerContainer = new FrameLayout(this);
        playerContainer.setVisibility(View.GONE);
        LinearLayout.LayoutParams playerContainerParams = new LinearLayout.LayoutParams(-1, dp(240));
        playerContainerParams.bottomMargin = dp(8);
        root.addView(playerContainer, playerContainerParams);
        // Controls are overlaid on the video surface, so they remain visible in fullscreen.
        playerControlsOverlay = new FrameLayout(this);
        playerControlsOverlay.setFocusable(false);
        playerContainer.addView(playerControlsOverlay,
            new FrameLayout.LayoutParams(-1, -1));

        ScrollView detailsScroll = new ScrollView(this);
        detailsScroll.setFillViewport(false);
        detailsScroll.setSmoothScrollingEnabled(true);
        detailsScroll.setFocusable(false);
        LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        details.setPadding(0, dp(8), 0, dp(22));
        detailsScroll.addView(details);
        root.addView(detailsScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        String type = item.optString("type", "");
        String detailTitle = "episode".equals(type) && !item.optString("original_title", "").isEmpty()
            ? item.optString("original_title") : item.optString("title", "تفاصيل العمل");
        String synopsisText = item.optString("synopsis", "").trim();
        boolean directPlayable = item.optBoolean("stream_authorized", false) &&
            isDirectHttpUrl(item.optString("stream_url", ""));
        boolean cloudPlayable = "episode".equals(type) && item.optBoolean("stream_authorized", false)
            && !BuildConfig.MEDIA_GATEWAY_URL.isEmpty();
        boolean playable = directPlayable || cloudPlayable;

        // Cinematic title panel: artwork first, with readable title and synopsis overlay.
        FrameLayout hero = new FrameLayout(this);
        hero.setBackground(cardBackground(false));
        hero.setClipToOutline(true);
        ImageView heroPoster = new ImageView(this);
        heroPoster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        heroPoster.setBackgroundColor(0xFF202737);
        bindPoster(heroPoster, item.optString("poster", ""));
        hero.addView(heroPoster, new FrameLayout.LayoutParams(-1, dp(286)));

        LinearLayout heroShade = new LinearLayout(this);
        heroShade.setOrientation(LinearLayout.VERTICAL);
        heroShade.setGravity(Gravity.BOTTOM);
        heroShade.setPadding(dp(18), dp(52), dp(18), dp(16));
        GradientDrawable shade = new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
            new int[] { 0xF510131D, 0xB510131D, 0x0010131D });
        heroShade.setBackground(shade);
        FrameLayout.LayoutParams shadeParams = new FrameLayout.LayoutParams(-1, -1);
        hero.addView(heroShade, shadeParams);

        TextView eyebrow = body(typeArabic(type).toUpperCase(new Locale("ar")));
        eyebrow.setTextSize(12);
        eyebrow.setTypeface(null, Typeface.BOLD);
        eyebrow.setTextColor(0xFFD8B77A);
        heroShade.addView(eyebrow, matchWrap());
        TextView title = heading(detailTitle);
        title.setTextSize(27);
        title.setTextColor(0xFFFFFFFF);
        heroShade.addView(title, matchWrap());
        if (!synopsisText.isEmpty()) {
            TextView heroSummary = body(synopsisText);
            heroSummary.setTextSize(13);
            heroSummary.setMaxLines(3);
            heroSummary.setTextColor(0xFFE4E8EF);
            heroShade.addView(heroSummary, matchWrap());
        }
        LinearLayout.LayoutParams heroParams = matchWrap();
        heroParams.bottomMargin = dp(14);
        details.addView(hero, heroParams);

        Button favoriteButton = actionButton(isFavorite(item) ? "♥ إزالة من قائمتي" : "♡ إضافة إلى قائمتي");
        favoriteButton.setOnClickListener(v -> {
            boolean nextFavorite = !isFavorite(item);
            setFavorite(item, nextFavorite);
            showDetails(item);
        });
        LinearLayout.LayoutParams favoriteParams = matchWrap();
        favoriteParams.bottomMargin = dp(12);
        details.addView(favoriteButton, favoriteParams);

        // Compact metadata strip for quick scanning on a TV screen.
        LinearLayout metadata = new LinearLayout(this);
        metadata.setOrientation(LinearLayout.HORIZONTAL);
        metadata.setGravity(Gravity.CENTER_VERTICAL);
        metadata.setPadding(dp(12), dp(10), dp(12), dp(10));
        metadata.setBackground(cardBackground(false));
        if (item.has("year")) addMetadataValue(metadata, "السنة", item.optString("year"));
        addMetadataValue(metadata, "النوع", typeArabic(type));
        if (item.has("season_number")) addMetadataValue(metadata, "الموسم", String.valueOf(item.optInt("season_number")));
        if (item.has("episode_number")) addMetadataValue(metadata, "الحلقة", String.valueOf(item.optInt("episode_number")));
        LinearLayout.LayoutParams metadataParams = matchWrap();
        metadataParams.bottomMargin = dp(12);
        details.addView(metadata, metadataParams);

        String original = item.optString("original_title", "").trim();
        if (!original.isEmpty() && !original.equalsIgnoreCase(detailTitle)) {
            TextView originalTitle = body("العنوان الأصلي: " + original);
            originalTitle.setTextColor(0xFFB8C1D0);
            details.addView(originalTitle, matchWrap());
        }
        String genres = join(item.optJSONArray("genres"));
        String countries = join(item.optJSONArray("country"));
        if (!"غير محدد".equals(genres)) details.addView(body("التصنيفات  •  " + genres), matchWrap());
        if (!"غير محدد".equals(countries)) details.addView(body("بلد الإنتاج  •  " + countries), matchWrap());

        if (!synopsisText.isEmpty()) {
            TextView synopsisHeading = heading("القصة");
            synopsisHeading.setTextSize(19);
            LinearLayout.LayoutParams synopsisHeadingParams = matchWrap();
            synopsisHeadingParams.topMargin = dp(12);
            details.addView(synopsisHeading, synopsisHeadingParams);
            TextView synopsis = body(synopsisText);
            synopsis.setTextSize(15);
            details.addView(synopsis, matchWrap());
        }

        if ("series".equals(type)) addSeriesEpisodes(details, item);

        long savedPosition = playbackPrefs().getLong("position_ms_" + item.optString("id", ""), 0L);
        Button play = actionButton(playable ? (savedPosition > 0 ? "متابعة المشاهدة  ▶" : "تشغيل الآن  ▶") : "معلومات العمل — لا يتوفر تشغيل معتمد");
        play.setEnabled(playable);
        LinearLayout.LayoutParams playParams = matchWrap();
        playParams.topMargin = dp(16);
        details.addView(play, playParams);
        if (!playable) {
            TextView playbackStatus = body("لن نستخدم روابط صفحات أو ملفات خارجية غير متحققة كمصادر بث.");
            playbackStatus.setTextSize(12);
            playbackStatus.setTextColor(0xFF9AA3B2);
            details.addView(playbackStatus, matchWrap());
        }

        LinearLayout controlsPanel = new LinearLayout(this);
        controlsPanel.setOrientation(LinearLayout.VERTICAL);
        controlsPanel.setPadding(dp(8), dp(4), dp(8), dp(6));
        controlsPanel.setBackgroundColor(0xE610131D);

        playerSeekBar = new SeekBar(this);
        playerSeekBar.setMax(1000);
        playerSeekBar.setFocusable(true);
        controlsPanel.addView(playerSeekBar, new LinearLayout.LayoutParams(-1, dp(34)));
        playerTimeLabel = body("00:00 / 00:00");
        playerTimeLabel.setTextSize(11);
        playerTimeLabel.setGravity(Gravity.CENTER);
        controlsPanel.addView(playerTimeLabel, matchWrap());
        playerSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) { }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {
                main.removeCallbacks(progressUpdater);
            }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                if (player == null) return;
                long duration = player.getLength();
                if (duration > 0) player.setTime((duration * seekBar.getProgress()) / 1000L);
                updatePlaybackProgress();
                if (player.isPlaying()) main.postDelayed(progressUpdater, 750);
            }
        });

        LinearLayout vlcControls = new LinearLayout(this);
        vlcControls.setOrientation(LinearLayout.HORIZONTAL);
        vlcControls.setGravity(Gravity.CENTER);
        Button rewindButton = actionButton("⏪ 10");
        vlcToggleButton = actionButton("▶ تشغيل");
        Button forwardButton = actionButton("10 ⏩");
        fullscreenButton = actionButton("⛶ ملء الشاشة");
        fullscreenButton.setVisibility(isTelevisionDevice() ? View.GONE : View.VISIBLE);
        vlcControls.addView(rewindButton, new LinearLayout.LayoutParams(0, dp(46), 1f));
        vlcControls.addView(vlcToggleButton, new LinearLayout.LayoutParams(0, dp(46), 1.2f));
        vlcControls.addView(forwardButton, new LinearLayout.LayoutParams(0, dp(46), 1f));
        vlcControls.addView(fullscreenButton, new LinearLayout.LayoutParams(0, dp(46), 1f));
        fullscreenButton.setOnClickListener(v -> {
            if (playerFullscreen) exitPlayerFullscreen(true);
            else enterPlayerFullscreen();
        });

        LinearLayout trackControls = new LinearLayout(this);
        trackControls.setOrientation(LinearLayout.HORIZONTAL);
        Button audioTrackButton = actionButton("الصوت");
        Button subtitleTrackButton = actionButton("الترجمة");
        Button nextEpisodeButton = actionButton("التالي");
        nextEpisodeButton.setVisibility("episode".equals(type) ? View.VISIBLE : View.GONE);
        trackControls.addView(audioTrackButton, new LinearLayout.LayoutParams(0, dp(42), 1f));
        trackControls.addView(subtitleTrackButton, new LinearLayout.LayoutParams(0, dp(42), 1f));
        trackControls.addView(nextEpisodeButton, new LinearLayout.LayoutParams(0, dp(42), 1f));
        audioTrackButton.setOnClickListener(v -> showTrackSelectionDialog(true));
        subtitleTrackButton.setOnClickListener(v -> showTrackSelectionDialog(false));
        nextEpisodeButton.setOnClickListener(v -> {
            JSONObject next = findNextEpisode(item);
            if (next == null) Toast.makeText(this, "هذه آخر حلقة متاحة", Toast.LENGTH_SHORT).show();
            else showDetails(next);
        });

        controlsPanel.addView(vlcControls, matchWrap());
        controlsPanel.addView(trackControls, matchWrap());
        FrameLayout.LayoutParams controlsParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM);
        controlsParams.setMargins(dp(6), 0, dp(6), dp(6));
        playerControlsOverlay.addView(controlsPanel, controlsParams);
        rewindButton.setOnClickListener(v -> {
            if (player != null) player.setTime(Math.max(0, player.getTime() - 10000));
        });
        vlcToggleButton.setOnClickListener(v -> {
            if (player == null) return;
            if (player.isPlaying()) { player.pause(); vlcToggleButton.setText("▶ متابعة"); }
            else { player.play(); vlcToggleButton.setText("⏸ إيقاف مؤقت"); }
        });
        forwardButton.setOnClickListener(v -> {
            if (player != null) {
                long duration = player.getLength();
                long target = player.getTime() + 10000;
                player.setTime(duration > 0 ? Math.min(duration, target) : target);
            }
        });
        play.setOnClickListener(v -> {
            if (directPlayable) play(item.optString("stream_url", ""));
            else if (cloudPlayable) showCloudPlaybackLogin(item, play);
        });
        setContentView(root);
        root.post(() -> (playable ? play : back).requestFocus());
    }

    private void addMetadataValue(LinearLayout parent, String label, String value) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        TextView valueView = body(value);
        valueView.setTextSize(15);
        valueView.setTypeface(null, Typeface.BOLD);
        valueView.setTextColor(0xFFD8B77A);
        valueView.setGravity(Gravity.CENTER);
        TextView labelView = body(label);
        labelView.setTextSize(10);
        labelView.setTextColor(0xFF9AA3B2);
        labelView.setGravity(Gravity.CENTER);
        cell.addView(valueView, matchWrap());
        cell.addView(labelView, matchWrap());
        parent.addView(cell, new LinearLayout.LayoutParams(0, -2, 1f));
    }

    private JSONObject findParentSeries(JSONObject episode) {
        if (!"episode".equals(episode.optString("type", ""))) return null;
        String seriesId = episode.optString("series_id", "").trim();
        if (seriesId.isEmpty()) return null;
        for (JSONObject candidate : allItems) {
            if ("series".equals(candidate.optString("type", "")) &&
                    seriesId.equals(candidate.optString("id", "").trim())) return candidate;
        }
        return null;
    }

    private JSONObject findNextEpisode(JSONObject current) {
        if (!"episode".equals(current.optString("type", ""))) return null;
        String seriesId = current.optString("series_id", "").trim();
        String seriesTitle = current.optString("series_title", "").trim();
        String seriesOriginal = current.optString("original_title", "").trim();
        List<JSONObject> episodes = new ArrayList<>();
        for (JSONObject candidate : allItems) {
            if (!"episode".equals(candidate.optString("type", ""))) continue;
            boolean sameSeries = !seriesId.isEmpty() && seriesId.equals(candidate.optString("series_id", "").trim());
            if (!sameSeries && !seriesTitle.isEmpty()) sameSeries = seriesTitle.equalsIgnoreCase(candidate.optString("series_title", "").trim());
            if (!sameSeries && !seriesOriginal.isEmpty()) sameSeries = seriesOriginal.equalsIgnoreCase(candidate.optString("original_title", "").trim());
            if (sameSeries) episodes.add(candidate);
        }
        Collections.sort(episodes, (left, right) -> {
            int season = Integer.compare(left.optInt("season_number", 1), right.optInt("season_number", 1));
            return season != 0 ? season : Integer.compare(left.optInt("episode_number", 0), right.optInt("episode_number", 0));
        });
        String currentId = current.optString("id", "");
        for (int i = 0; i < episodes.size() - 1; i++) {
            if (currentId.equals(episodes.get(i).optString("id", ""))) return episodes.get(i + 1);
        }
        return null;
    }

    private void addSeriesEpisodes(LinearLayout details, JSONObject series) {
        String seriesOriginal = series.optString("original_title", "").trim();
        String seriesTitle = series.optString("title", "").trim();
        String seriesId = series.optString("id", "").trim();
        List<JSONObject> episodes = new ArrayList<>();
        for (JSONObject candidate : allItems) {
            if (!"episode".equals(candidate.optString("type", ""))) continue;
            String episodeOriginal = candidate.optString("original_title", "").trim();
            String linkedSeriesId = candidate.optString("series_id", "").trim();
            boolean sameSeries = !seriesId.isEmpty() && seriesId.equals(linkedSeriesId);
            if (!sameSeries && !seriesOriginal.isEmpty()) {
                sameSeries = seriesOriginal.equalsIgnoreCase(episodeOriginal);
            }
            if (!sameSeries && !seriesTitle.isEmpty()) {
                sameSeries = seriesTitle.equalsIgnoreCase(candidate.optString("series_title", "").trim());
            }
            if (sameSeries) episodes.add(candidate);
        }

        TextView sectionTitle = heading("المواسم والحلقات");
        LinearLayout.LayoutParams sectionParams = matchWrap();
        sectionParams.topMargin = dp(20);
        details.addView(sectionTitle, sectionParams);

        if (episodes.isEmpty()) {
            details.addView(body("لم تُضف حلقات لهذا المسلسل بعد."), matchWrap());
            return;
        }

        Collections.sort(episodes, (left, right) -> {
            int seasonCompare = Integer.compare(left.optInt("season_number", 1), right.optInt("season_number", 1));
            if (seasonCompare != 0) return seasonCompare;
            return Integer.compare(left.optInt("episode_number", 0), right.optInt("episode_number", 0));
        });

        int activeSeason = -1;
        LinearLayout seasonCard = null;
        for (JSONObject episode : episodes) {
            int season = episode.optInt("season_number", 1);
            int number = episode.optInt("episode_number", 0);
            if (season != activeSeason) {
                activeSeason = season;
                seasonCard = new LinearLayout(this);
                seasonCard.setOrientation(LinearLayout.VERTICAL);
                seasonCard.setPadding(dp(12), dp(8), dp(12), dp(10));
                seasonCard.setBackground(cardBackground(false));
                LinearLayout.LayoutParams cardParams = matchWrap();
                cardParams.topMargin = dp(12);
                details.addView(seasonCard, cardParams);

                TextView seasonHeading = heading("الموسم " + season);
                seasonHeading.setTextSize(19);
                seasonCard.addView(seasonHeading, matchWrap());
                int count = 0;
                for (JSONObject candidate : episodes) {
                    if (candidate.optInt("season_number", 1) == season) count++;
                }
                TextView seasonMeta = body(count + (count == 1 ? " حلقة" : " حلقات"));
                seasonMeta.setTextSize(12);
                seasonMeta.setTextColor(0xFF9AA3B2);
                seasonCard.addView(seasonMeta, matchWrap());
            }

            final JSONObject selectedEpisode = episode;
            String episodeTitle = episode.optString("title", "").trim();
            if (episodeTitle.isEmpty()) episodeTitle = "الحلقة " + number;
            String label = String.format(Locale.getDefault(), "%02d  •  %s", number, episodeTitle);
            Button episodeButton = actionButton(label);
            episodeButton.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            episodeButton.setPadding(dp(14), dp(8), dp(14), dp(8));
            episodeButton.setMinHeight(dp(58));
            episodeButton.setTextSize(15);
            LinearLayout.LayoutParams episodeParams = matchWrap();
            episodeParams.topMargin = dp(6);
            seasonCard.addView(episodeButton, episodeParams);

            String synopsis = episode.optString("synopsis", "").trim();
            if (!synopsis.isEmpty()) {
                TextView summary = body(synopsis);
                summary.setTextSize(12);
                summary.setMaxLines(2);
                seasonCard.addView(summary, matchWrap());
            }
            episodeButton.setOnClickListener(v -> showDetails(selectedEpisode));
        }
    }

    private android.content.SharedPreferences playbackPrefs() {
        return getSharedPreferences("riwaq_playback", MODE_PRIVATE);
    }

    private List<JSONObject> getContinueWatchingItems() {
        List<JSONObject> saved = new ArrayList<>();
        for (JSONObject item : allItems) {
            String id = item.optString("id", "").trim();
            if (id.isEmpty() || !item.optBoolean("stream_authorized", false)) continue;
            long position = playbackPrefs().getLong("position_ms_" + id, 0L);
            long duration = playbackPrefs().getLong("duration_ms_" + id, 0L);
            if (position > 0 && (duration <= 0 || position < duration)) saved.add(item);
        }
        Collections.sort(saved, (a, b) -> Long.compare(
            playbackPrefs().getLong("updated_ms_" + b.optString("id", ""), 0L),
            playbackPrefs().getLong("updated_ms_" + a.optString("id", ""), 0L)));
        return saved;
    }

    private String formatPlaybackTime(long millis) {
        long seconds = Math.max(0, millis / 1000);
        return String.format(Locale.getDefault(), "%02d:%02d", seconds / 60, seconds % 60);
    }

    private void savePlaybackProgress() {
        if (player == null || playingItem == null) return;
        String id = playingItem.optString("id", "").trim();
        if (id.isEmpty() || !playingItem.optBoolean("stream_authorized", false)) return;
        long position = player.getTime();
        long duration = player.getLength();
        if (position <= 0 || duration <= 0 || position >= duration) return;
        playbackPrefs().edit().putLong("position_ms_" + id, position)
            .putLong("duration_ms_" + id, duration)
            .putLong("updated_ms_" + id, System.currentTimeMillis()).apply();
    }

    private void clearPlaybackProgress() {
        if (playingItem == null) return;
        String id = playingItem.optString("id", "").trim();
        if (!id.isEmpty()) playbackPrefs().edit().remove("position_ms_" + id)
            .remove("duration_ms_" + id).remove("updated_ms_" + id).apply();
    }

    private void play(String raw) {
        if (!isDirectHttpUrl(raw) || selectedItem == null ||
                !selectedItem.optBoolean("stream_authorized", false)) {
            Toast.makeText(this, "رابط التشغيل غير صالح أو غير معتمد", Toast.LENGTH_LONG).show();
            return;
        }
        releasePlaybackForNewMedia();
        playingItem = selectedItem;
        try {
            if (libVLC == null) {
                ArrayList<String> options = new ArrayList<>();
                options.add("--network-caching=1500");
                options.add("--file-caching=1000");
                options.add("--avcodec-hw=any");
                libVLC = new LibVLC(this, options);
            }
            player = new MediaPlayer(libVLC);
            if (playerContainer == null) {
                throw new IllegalStateException("مساحة عرض الفيديو غير جاهزة");
            }
            if (playerView == null) {
                playerView = new VLCVideoLayout(this);
                playerView.setFocusable(true);
            }
            if (playerView.getParent() instanceof ViewGroup) {
                ((ViewGroup) playerView.getParent()).removeView(playerView);
            }
            // Keep the controls overlay; insert the VLC surface underneath it.
            if (playerView.getParent() instanceof ViewGroup) {
                ((ViewGroup) playerView.getParent()).removeView(playerView);
            }
            playerContainer.addView(playerView, 0,
                new FrameLayout.LayoutParams(-1, -1));
            if (playerControlsOverlay != null) playerControlsOverlay.bringToFront();
            playerContainer.setVisibility(View.VISIBLE);
            if (isTelevisionDevice()) enterPlayerFullscreen();
            player.attachViews(playerView, null, false, false);
            player.setEventListener(event -> main.post(() -> {
                if (player == null || playingItem == null) return;
                switch (event.type) {
                    case MediaPlayer.Event.Buffering:
                        Toast.makeText(MainActivity.this, "جارٍ تحميل الفيديو…", Toast.LENGTH_SHORT).show();
                        break;
                    case MediaPlayer.Event.Playing:
                        if (vlcToggleButton != null) vlcToggleButton.setText("⏸ إيقاف مؤقت");
                        long resumeAt = playbackPrefs().getLong("position_ms_" + playingItem.optString("id", ""), 0L);
                        if (resumeAt > 0 && player.getTime() <= 0) player.setTime(resumeAt);
                        main.removeCallbacks(progressSaver);
                        main.postDelayed(progressSaver, 5000);
                        main.removeCallbacks(progressUpdater);
                        main.post(progressUpdater);
                        String itemId = playingItem.optString("id", "");
                        if (!itemId.isEmpty()) {
                            android.content.SharedPreferences prefs = getSharedPreferences("riwaq_usage", MODE_PRIVATE);
                            prefs.edit().putInt("play_count_" + itemId, prefs.getInt("play_count_" + itemId, 0) + 1).apply();
                        }
                        break;
                    case MediaPlayer.Event.Paused:
                        if (vlcToggleButton != null) vlcToggleButton.setText("▶ متابعة");
                        main.removeCallbacks(progressUpdater);
                        main.removeCallbacks(progressSaver);
                        savePlaybackProgress();
                        break;
                    case MediaPlayer.Event.EndReached:
                        main.removeCallbacks(progressUpdater);
                        main.removeCallbacks(progressSaver);
                        clearPlaybackProgress();
                        if (vlcToggleButton != null) vlcToggleButton.setText("▶ إعادة التشغيل");
                        break;
                    case MediaPlayer.Event.EncounteredError:
                        main.removeCallbacks(progressSaver);
                        Toast.makeText(MainActivity.this, "تعذر تشغيل البث عبر VLC. تحقق من صلاحية الرابط ووجود الملف.", Toast.LENGTH_LONG).show();
                        break;
                    case MediaPlayer.Event.Stopped:
                        main.removeCallbacks(progressUpdater);
                        main.removeCallbacks(progressSaver);
                        savePlaybackProgress();
                        break;
                    default:
                        break;
                }
            }));
            Media media = new Media(libVLC, Uri.parse(raw));
            media.setHWDecoderEnabled(true, false);
            media.addOption(":network-caching=1500");
            player.setMedia(media);
            media.release();
            player.play();
        } catch (Exception error) {
            releasePlayer();
            String message = error.getMessage() == null ? "خطأ في تهيئة VLC" : error.getMessage();
            Toast.makeText(this, "تعذر تشغيل VLC: " + message, Toast.LENGTH_LONG).show();
        }
    }
    private void showCloudPlaybackLogin(JSONObject item, Button playButton) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(4));
        EditText email = new EditText(this);
        email.setSingleLine(true);
        email.setHint("البريد الإلكتروني لحساب رِواق");
        email.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText password = new EditText(this);
        password.setSingleLine(true);
        password.setHint("كلمة المرور");
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        form.addView(email, matchWrap());
        form.addView(password, matchWrap());

        androidx.appcompat.app.AlertDialog dialog = new androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("تسجيل الدخول للتشغيل")
            .setMessage("أدخل بيانات حساب Supabase التجريبي للحصول على رابط بث مؤقت. لن تُحفظ كلمة المرور.")
            .setView(form)
            .setNegativeButton("إلغاء", (d, which) -> d.dismiss())
            .setPositiveButton("تسجيل الدخول والتشغيل", null)
            .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            .setOnClickListener(v -> {
                String emailValue = email.getText().toString().trim();
                String passwordValue = password.getText().toString();
                if (emailValue.isEmpty() || passwordValue.isEmpty()) {
                    Toast.makeText(this, "أدخل البريد الإلكتروني وكلمة المرور", Toast.LENGTH_SHORT).show();
                    return;
                }
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                playButton.setEnabled(false);
                io.execute(() -> {
                    try {
                        String accessToken = authenticateForPlayback(emailValue, passwordValue);
                        String mediaUrl = requestAuthorizedMediaUrl(item.optString("id", ""), accessToken);
                        main.post(() -> {
                            if (dialog.isShowing()) dialog.dismiss();
                            playButton.setEnabled(true);
                            play(mediaUrl);
                        });
                    } catch (Exception error) {
                        String message = error.getMessage() == null ? "تعذر الحصول على رابط التشغيل" : error.getMessage();
                        main.post(() -> {
                            if (dialog.isShowing()) dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                            playButton.setEnabled(true);
                            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                        });
                    }
                });
            }));
        dialog.show();
    }

    private String authenticateForPlayback(String email, String password) throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("email", email);
        payload.put("password", password);
        JSONObject response = new JSONObject(postJson(
            BuildConfig.SUPABASE_URL.replaceAll("/+$", "") + "/auth/v1/token?grant_type=password",
            payload, null));
        String token = response.optString("access_token", "");
        if (token.isEmpty()) throw new IllegalStateException("لم يُرجع خادم المصادقة رمز جلسة صالحًا");
        return token;
    }

    private String requestAuthorizedMediaUrl(String catalogItemId, String accessToken) throws Exception {
        String encodedItemId = java.net.URLEncoder.encode(catalogItemId, "UTF-8");
        JSONObject issued = new JSONObject(postJson(
            BuildConfig.MEDIA_GATEWAY_URL.replaceAll("/+$", "") + "/token/item/" + encodedItemId,
            new JSONObject(), accessToken));
        String mediaUrl = issued.optString("url", "");
        if (!isDirectHttpUrl(mediaUrl)) throw new IllegalStateException("بوابة البث لم تُرجع رابطًا صالحًا");
        return mediaUrl;
    }

    private String postJson(String target, JSONObject payload, String bearer) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(target).openConnection();
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(20000);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY);
        if (bearer != null) connection.setRequestProperty("Authorization", "Bearer " + bearer);
        try {
            byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            connection.getOutputStream().write(bytes);
            int code = connection.getResponseCode();
            String body = readHttpBody(connection, code);
            if (code < 200 || code >= 300) {
                String message = "HTTP " + code;
                try {
                    JSONObject error = new JSONObject(body);
                    message = error.optString("msg", error.optString("message", error.optString("error_description", message)));
                } catch (Exception ignored) { }
                throw new IllegalStateException("فشل طلب المصادقة/البث: " + message);
            }
            return body;
        } finally {
            connection.disconnect();
        }
    }

    private String readHttpBody(HttpURLConnection connection, int code) throws Exception {
        InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
        if (stream == null) return "";
        try (InputStream input = stream;
             BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            StringBuilder body = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) body.append(line);
            return body.toString();
        }
    }

    private boolean isDirectHttpUrl(String raw) {
        if (raw == null || raw.trim().isEmpty()) return false;
        Uri uri = Uri.parse(raw.trim());
        String scheme = uri.getScheme();
        return uri.getHost() != null && ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme));
    }

    private boolean hasGenre(JSONObject item, String expected) {
        JSONArray genres = item.optJSONArray("genres");
        if (genres == null) return false;
        for (int i = 0; i < genres.length(); i++) {
            if (expected.equalsIgnoreCase(genres.optString(i))) return true;
        }
        return false;
    }

    private String join(JSONArray array) {
        if (array == null || array.length() == 0) return "غير محدد";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < array.length(); i++) {
            if (i > 0) out.append("، ");
            out.append(array.optString(i));
        }
        return out.toString();
    }

    private String typeArabic(String type) {
        if ("movie".equals(type)) return "فيلم";
        if ("episode".equals(type)) return "حلقة";
        if ("series".equals(type)) return "مسلسل";
        return "غير محدد";
    }

    private LinearLayout baseLayout() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(16), dp(14), dp(16), dp(12));
        layout.setBackgroundColor(0xFF10131D);
        return layout;
    }

    private TextView heading(String value) {
        TextView view = body(value);
        view.setTextSize(25);
        view.setTypeface(null, Typeface.BOLD);
        view.setTextColor(0xFFD8B77A);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private TextView body(String value) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(0xFFE4E8EF);
        view.setTextSize(14);
        view.setPadding(0, dp(7), 0, dp(7));
        return view;
    }

    private Button actionButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setFocusable(true);
        button.setBackground(filterBackground(false));
        button.setOnFocusChangeListener((v, focused) -> {
            button.setBackground(filterBackground(focused));
            button.animate().scaleX(focused ? 1.025f : 1f)
                .scaleY(focused ? 1.025f : 1f).setDuration(100).start();
        });
        return button;
    }

    private GradientDrawable cardBackground(boolean focused) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(focused ? 0xFF35445D : 0xFF202737);
        drawable.setCornerRadius(dp(12));
        drawable.setStroke(dp(focused ? 2 : 1), focused ? 0xFFD8B77A : 0xFF30384A);
        return drawable;
    }

    private GradientDrawable filterBackground(boolean focused) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(focused ? 0xFFD8B77A : 0xFF202737);
        drawable.setCornerRadius(dp(9));
        drawable.setStroke(dp(focused ? 2 : 1), focused ? 0xFFFFE4AE : 0xFF3A4355);
        return drawable;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private boolean isTelevisionDevice() {
        android.content.res.Configuration configuration = getResources().getConfiguration();
        return getPackageManager().hasSystemFeature("android.software.leanback") ||
            (configuration.uiMode & android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
                android.content.res.Configuration.UI_MODE_TYPE_TELEVISION;
    }

    private void enterPlayerFullscreen() {
        if (playerFullscreen || playerContainer == null) return;
        if (playerContainer.getParent() instanceof ViewGroup) {
            ((ViewGroup) playerContainer.getParent()).removeView(playerContainer);
        }
        fullscreenRoot = new FrameLayout(this);
        fullscreenRoot.setBackgroundColor(0xFF000000);
        playerContainer.setVisibility(View.VISIBLE);
        fullscreenRoot.addView(playerContainer, new FrameLayout.LayoutParams(-1, -1));
        if (!isTelevisionDevice()) {
            fullscreenExitButton = actionButton("✕ خروج");
            FrameLayout.LayoutParams exitParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48), Gravity.TOP | Gravity.END);
            exitParams.setMargins(dp(12), dp(12), dp(12), dp(12));
            fullscreenExitButton.setOnClickListener(v -> exitPlayerFullscreen(true));
            fullscreenRoot.addView(fullscreenExitButton, exitParams);
        }
        previousSystemUiVisibility = getWindow().getDecorView().getSystemUiVisibility();
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_FULLSCREEN |
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY |
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        playerFullscreen = true;
        setContentView(fullscreenRoot);
        if (fullscreenButton != null) fullscreenButton.setText("⛶ خروج من ملء الشاشة");
    }

    private void exitPlayerFullscreen(boolean restoreDetails) {
        if (!playerFullscreen) return;
        if (playerContainer != null && playerContainer.getParent() instanceof ViewGroup) {
            ((ViewGroup) playerContainer.getParent()).removeView(playerContainer);
        }
        getWindow().getDecorView().setSystemUiVisibility(previousSystemUiVisibility);
        playerFullscreen = false;
        fullscreenRoot = null;
        fullscreenExitButton = null;
        if (restoreDetails && detailsRoot != null) {
            if (playerContainer != null) {
                // Preserve VLCVideoLayout and its attached surface when leaving fullscreen.
                // Only reparent the container; never clear its children while playback is active.
                playerContainer.setVisibility(View.VISIBLE);
                if (playerContainer.getParent() instanceof ViewGroup) {
                    ((ViewGroup) playerContainer.getParent()).removeView(playerContainer);
                }
                detailsRoot.addView(playerContainer, 1,
                    new LinearLayout.LayoutParams(-1, dp(240)));
            }
            setContentView(detailsRoot);
        }
        if (fullscreenButton != null) fullscreenButton.setText("⛶ ملء الشاشة");
    }

    private void releasePlaybackForNewMedia() {
        main.removeCallbacks(progressSaver);
        main.removeCallbacks(progressUpdater);
        savePlaybackProgress();
        if (player != null) {
            try { player.stop(); player.detachViews(); player.release(); }
            catch (Exception ignored) { }
            player = null;
        }
        playingItem = null;
        if (libVLC != null) { libVLC.release(); libVLC = null; }
        if (playerView != null) {
            if (playerView.getParent() instanceof ViewGroup) {
                ((ViewGroup) playerView.getParent()).removeView(playerView);
            }
            playerView = null;
        }
        // Keep the existing controls overlay and its buttons alive while replacing media.
        if (vlcToggleButton != null) vlcToggleButton.setText("▶ تشغيل");
        if (playerSeekBar != null) playerSeekBar.setProgress(0);
        if (playerTimeLabel != null) playerTimeLabel.setText("00:00 / 00:00");
    }

    private void updatePlaybackProgress() {
        if (player == null || playerSeekBar == null || playerTimeLabel == null) return;
        long duration = player.getLength();
        long position = player.getTime();
        if (duration <= 0 || position < 0) return;
        if (!playerSeekBar.isPressed()) {
            playerSeekBar.setProgress((int) Math.min(1000L, (position * 1000L) / duration));
        }
        playerTimeLabel.setText(formatPlaybackTime(position) + " / " + formatPlaybackTime(duration));
    }

    private String formatPlaybackTime(long milliseconds) {
        long totalSeconds = Math.max(0, milliseconds / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        return hours > 0
            ? String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
            : String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds);
    }

    private void showTrackSelectionDialog(boolean audio) {
        if (player == null) {
            Toast.makeText(this, "ابدأ تشغيل الفيديو أولاً", Toast.LENGTH_SHORT).show();
            return;
        }
        MediaPlayer.TrackDescription[] tracks = audio ? player.getAudioTracks() : player.getSpuTracks();
        if (tracks == null || tracks.length == 0) {
            Toast.makeText(this, audio ? "لا توجد مسارات صوت إضافية" : "لا توجد ترجمات مدمجة", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[tracks.length];
        int selected = -1;
        int activeId = audio ? player.getAudioTrack() : player.getSpuTrack();
        for (int i = 0; i < tracks.length; i++) {
            labels[i] = tracks[i].name == null || tracks[i].name.trim().isEmpty()
                ? (tracks[i].id == -1 ? "إيقاف" : "مسار " + (i + 1))
                : tracks[i].name;
            if (tracks[i].id == activeId) selected = i;
        }
        new AlertDialog.Builder(this)
            .setTitle(audio ? "اختيار مسار الصوت" : "اختيار الترجمة")
            .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                if (player != null) {
                    if (audio) player.setAudioTrack(tracks[which].id);
                    else player.setSpuTrack(tracks[which].id);
                }
                dialog.dismiss();
            })
            .setNegativeButton("إغلاق", null)
            .show();
    }

    private void releasePlayer() {
        exitPlayerFullscreen(false);
        releasePlaybackForNewMedia();
        if (playerContainer != null) {
            if (playerContainer.getParent() instanceof ViewGroup) {
                ((ViewGroup) playerContainer.getParent()).removeView(playerContainer);
            }
            playerContainer.removeAllViews();
            playerControlsOverlay = null;
            playerSeekBar = null;
            playerTimeLabel = null;
            playerContainer.setVisibility(View.GONE);
        }
        if (fullscreenButton != null) fullscreenButton.setText("⛶ ملء الشاشة");
    }

    @Override public void onBackPressed() {
        if (playerFullscreen) {
            exitPlayerFullscreen(true);
            return;
        }
        if (selectedItem != null) {
            selectedItem = null;
            showLibrary();
        } else {
            super.onBackPressed();
        }
    }

    @Override protected void onStop() {
        if (playerFullscreen) exitPlayerFullscreen(true);
        super.onStop();
        releasePlayer();
    }

    @Override protected void onDestroy() {
        releasePlayer();
        io.shutdownNow();
        posterIo.shutdownNow();
        super.onDestroy();
    }
}
