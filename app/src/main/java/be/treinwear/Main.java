package be.treinwear;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.text.SimpleDateFormat;
import java.util.*;

public class Main extends Activity {
    static final int BLUE = 0xFF0066AD, PALE = 0xFFD6E7F5, BG = 0xFFF2F6FA, WHITE = 0xFFFFFFFF,
        INK = 0xFF101820, GREY = 0xFF5F6770, GREEN = 0xFF23805A, RED = 0xFFD0101C;
    SharedPreferences prefs;
    final Handler handler = new Handler(Looper.getMainLooper());
    final List<String> stations = new ArrayList<>();
    String from = "", to = "";
    Calendar when;
    boolean arriveBy;
    int screen, request;   // 0 start, 1 overige, 2 resultaten, 3 details, 4 trein
    LinearLayout results;
    JSONObject current;
    TextView updated;
    String lastError = "";
    long nextCall;
    long listTime;   // van wanneer de treinopties zijn
    long savedAt;   // 0 = vers antwoord, anders tijdstip van de bewaarde kopie
    final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newCachedThreadPool();
    final Map<String, String> ids = new HashMap<>(), aliases = new HashMap<>();
    final Map<String, Double> busy = new HashMap<>();
    final Map<String, String> hays = new HashMap<>();
    int legColor = BLUE;
    String legTrain = "";
    boolean dragging;
    float downX, downY;
    final Runnable refresh = new Runnable() { public void run() { load(); handler.postDelayed(this, 60000); } };

    interface Reply { void got(JSONObject o) throws JSONException; }
    interface Choice { void chosen(String s); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        System.setProperty("http.keepAlive", "false");   // geen dode verbindingen hergebruiken
        prefs = getSharedPreferences("trein", 0);
        from = prefs.getString("from", "");
        to = prefs.getString("to", "");
        try { parseStations(new JSONObject(prefs.getString("stations", "{}"))); } catch (JSONException ignored) {}
        fetch("stations?", -1, o -> { prefs.edit().putString("stations", o.toString()).apply(); parseStations(o); }, () -> { if (stations.isEmpty()) error(); });
        loadInfo();
        home();
    }
    @Override protected void onPause() { super.onPause(); handler.removeCallbacks(refresh); }
    @Override protected void onResume() { super.onResume(); if (screen == 2) { handler.removeCallbacks(refresh); handler.post(refresh); } }
    @Override public void onBackPressed() {
        if (screen == 4) details(current); else if (screen == 3) search(); else if (screen != 0) home(); else super.onBackPressed();
    }

    // Vegen naar rechts = een pagina terug (het systeem zou de app sluiten)
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { downX = e.getRawX(); downY = e.getRawY(); }
        else if (e.getActionMasked() == MotionEvent.ACTION_UP && !dragging) {
            float dx = e.getRawX() - downX, dy = Math.abs(e.getRawY() - downY);
            if (dx > getResources().getDisplayMetrics().widthPixels * 0.3f && dy < dx / 2) {
                e.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(e);
                onBackPressed();
                return true;
            }
        }
        return super.dispatchTouchEvent(e);
    }

    // ---------- bouwstenen ----------
    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    int side() { return getResources().getDisplayMetrics().widthPixels / 12; }
    GradientDrawable box(int fill, int border, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (border != 0) g.setStroke(dp(1), border);
        return g;
    }
    TextView text(ViewGroup p, String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        p.addView(t);
        return t;
    }
    TextView chip(ViewGroup p, String s, int fill, int color, Runnable click) {
        TextView t = text(p, s, 13, color);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(9), dp(8), dp(9));
        t.setBackground(box(fill, 0, 18));
        t.setOnClickListener(v -> click.run());
        return t;
    }
    LinearLayout column(ViewGroup p, int fill, int radius) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(box(fill, 0, radius));
        if (p != null) p.addView(l, new LinearLayout.LayoutParams(-1, -2));
        return l;
    }
    LinearLayout row(ViewGroup p) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        p.addView(l, new LinearLayout.LayoutParams(-1, -2));
        return l;
    }
    void weight(View v, int w) { v.setLayoutParams(new LinearLayout.LayoutParams(0, -2, w)); }
    void pad(View v, int top, int bottom) { v.setPadding(side(), dp(top), side(), dp(bottom)); }

    LinearLayout page(int s) {
        screen = s;
        request++;
        handler.removeCallbacks(refresh);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout l = column(null, BG, 0);
        l.setPadding(0, 0, 0, side() * 4);
        scroll.addView(l);
        setContentView(scroll);
        return l;
    }
    LinearLayout header(LinearLayout l, String title) {
        LinearLayout h = column(l, BLUE, 0);
        pad(h, 24, 10);
        text(h, title, 16, WHITE).setGravity(Gravity.CENTER);
        return h;
    }
    void routeCard(LinearLayout head, Runnable after) {
        LinearLayout card = column(head, WHITE, 12);
        card.setPadding(dp(8), dp(4), dp(6), dp(4));
        LinearLayout r = row(card);
        LinearLayout fields = column(null, WHITE, 0);
        r.addView(fields);
        weight(fields, 1);
        String[] labels = {"○ Van:", "○ Naar:"}, values = {from, to};
        for (int i = 0; i < 2; i++) {
            int n = i;
            LinearLayout f = column(fields, WHITE, 0);
            text(f, labels[i], 10, GREY);
            text(f, values[i].isEmpty() ? "station" : values[i], 14, values[i].isEmpty() ? GREY : INK);
            f.setOnClickListener(v -> pick(s -> { if (n == 0) from = s; else to = s; after.run(); }));
        }
        TextView swap = chip(r, "⇅", BLUE, WHITE, () -> { String t = from; from = to; to = t; after.run(); });
        swap.setLayoutParams(new LinearLayout.LayoutParams(dp(36), -2));
    }

    // ---------- voorpagina ----------
    void home() {
        LinearLayout l = page(0);
        LinearLayout h = header(l, "Wat zoek je?");
        routeCard(h, this::home);
        LinearLayout time = column(l, WHITE, 0);
        pad(time, 8, 8);
        text(time, arriveBy ? "Aankomst:" : "Vertrek:", 10, GREY);
        text(time, when == null ? "nu" : format("EEE d/M, HH:mm", when.getTime()), 14, INK);
        time.setOnClickListener(v -> timeScreen());
        LinearLayout body = column(l, BG, 0);
        pad(body, 8, 8);
        chip(body, "Zoeken", BLUE, WHITE, this::search);
        LinearLayout title = row(body);
        title.setPadding(0, dp(12), 0, dp(4));
        weight(text(title, "Favorieten", 14, INK), 1);
        TextView plus = text(title, "  +  ", 24, 0xFFC24E12);
        plus.setOnClickListener(v -> pick(s -> { List<String> f = favorites(); f.add(s + "|" + s); saveFavorites(f); home(); }));
        body.addView(new Tiles(favorites()));
    }

    /** Raster met favorieten: even vasthouden en naar een andere slepen. */
    class Tiles extends GridLayout {
        final List<TextView> tiles = new ArrayList<>();
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        int source = -1, target = -1;
        float x, y;
        Tiles(List<String> favs) {
            super(Main.this);
            setColumnCount(2);
            setWillNotDraw(false);
            int width = (getResources().getDisplayMetrics().widthPixels - 2 * side()) / 2 - dp(4);
            for (int i = 0; i < favs.size(); i++) {
                int n = i;
                String[] f = favs.get(i).split("\\|", 2);
                TextView t = text(this, f[0], 12, INK);
                t.setSingleLine();
                t.setEllipsize(TextUtils.TruncateAt.END);
                t.setBackground(box(WHITE, BLUE, 0));
                t.setGravity(Gravity.CENTER_VERTICAL);
                t.setPadding(dp(6), 0, dp(22), 0);
                GridLayout.LayoutParams p = new GridLayout.LayoutParams();
                p.width = width;
                p.height = dp(46);
                p.setMargins(dp(2), dp(2), dp(2), dp(2));
                p.setGravity(Gravity.FILL);
                t.setLayoutParams(p);
                tiles.add(t);
                Runnable start = () -> {
                    source = n;
                    dragging = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    t.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    paintTiles();
                };
                float[] down = new float[2];
                t.setOnTouchListener((v, e) -> {
                    x = t.getLeft() + e.getX();
                    y = t.getTop() + e.getY();
                    int a = e.getActionMasked();
                    if (a == MotionEvent.ACTION_DOWN) {
                        down[0] = x; down[1] = y;
                        handler.postDelayed(start, 250);
                    } else if (a == MotionEvent.ACTION_MOVE) {
                        if (source < 0) {
                            if (Math.hypot(x - down[0], y - down[1]) > dp(10)) handler.removeCallbacks(start);
                        } else {
                            target = -1;
                            for (int j = 0; j < tiles.size(); j++) {
                                View o = tiles.get(j);
                                if (j != source && x >= o.getLeft() && x <= o.getRight() && y >= o.getTop() && y <= o.getBottom()) target = j;
                            }
                            paintTiles();
                        }
                    } else {
                        handler.removeCallbacks(start);
                        int s = source, d = target;
                        source = target = -1;
                        dragging = false;
                        paintTiles();
                        if (a == MotionEvent.ACTION_UP) {
                            if (s >= 0 && d >= 0) {
                                from = favs.get(s).split("\\|", 2)[1];
                                to = favs.get(d).split("\\|", 2)[1];
                                when = null;
                                arriveBy = false;
                                search();
                            } else if (s < 0 && Math.hypot(x - down[0], y - down[1]) <= dp(10)) {
                                if (e.getX() > t.getWidth() * 0.6f) edit(n);
                                else { if (from.isEmpty()) from = f[1]; else to = f[1]; home(); }
                            }
                        }
                    }
                    return true;
                });
            }
        }
        void paintTiles() {
            for (int i = 0; i < tiles.size(); i++) {
                boolean on = i == source || i == target;
                tiles.get(i).setBackground(box(i == source ? BLUE : i == target ? GREEN : WHITE, BLUE, 0));
                tiles.get(i).setTextColor(on ? WHITE : INK);
            }
            invalidate();
        }
        @Override protected void dispatchDraw(Canvas c) {
            super.dispatchDraw(c);
            for (int i = 0; i < tiles.size(); i++) {
                View o = tiles.get(i);
                paint.setColor(i == source || i == target ? WHITE : GREY);
                for (int k = -1; k <= 1; k++)
                    c.drawCircle(o.getRight() - dp(10), (o.getTop() + o.getBottom()) / 2f + k * dp(6), dp(2), paint);
            }
            if (source < 0) return;
            View s = tiles.get(source);
            float sx = s.getLeft() + s.getWidth() / 2f, sy = s.getTop() + s.getHeight() / 2f;
            paint.setColor(INK);
            paint.setStrokeWidth(dp(2));
            c.drawLine(sx, sy, x, y, paint);
            c.drawCircle(sx, sy, dp(6), paint);
            c.drawCircle(x, y, dp(6), paint);
        }
    }

    void edit(int n) {
        List<String> favs = favorites();
        String[] f = favs.get(n).split("\\|", 2);
        LinearLayout l = page(1);
        header(l, f[1]);
        EditText name = new EditText(this);
        name.setText(f[0]);
        name.setTextColor(INK);
        name.setSingleLine();
        l.addView(name);
        chip(l, "Naam opslaan", BLUE, WHITE, () -> {
            favs.set(n, name.getText().toString().replace("|", "").replace("\n", "") + "|" + f[1]);
            saveFavorites(favs); home();
        });
        chip(l, "Verwijderen", WHITE, RED, () -> { favs.remove(n); saveFavorites(favs); home(); });
    }

    // ---------- station kiezen ----------
    static String norm(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
            .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }
    /** Drukte per station (aantal treinen) uit de open stationslijst van iRail, eenmalig opgehaald. */
    void loadInfo() {
        parseInfo(prefs.getString("info", ""));
        if (!busy.isEmpty()) return;
        pool.execute(() -> {
            try {
                String csv = download("https://raw.githubusercontent.com/iRail/stations/master/stations.csv");
                runOnUiThread(() -> { prefs.edit().putString("info", csv).apply(); parseInfo(csv); });
            } catch (IOException ignored) {}
        });
    }
    void parseInfo(String csv) {
        hays.clear();
        for (String line : csv.split("\n")) {
            String[] c = line.trim().split(",", -1);
            if (c.length < 12 || !c[0].startsWith("http")) continue;
            try {
                String id = c[0].substring(c[0].lastIndexOf('/') + 1);
                double n = c[11].isEmpty() ? 0 : Double.parseDouble(c[11]);
                // Vlaanderen en Brussel eerst (ruwe grens op breedtegraad)
                if (c[8].equals("be") && Double.parseDouble(c[10]) >= 50.76) n *= 3;
                busy.put(id, n);
                aliases.put(id, c[1] + " " + c[2] + " " + c[3] + " " + c[5]);
            } catch (NumberFormatException ignored) {}
        }
    }
    double busyness(String name) {
        Double d = busy.get(ids.get(name));
        return d == null ? 0 : d;
    }
    List<String> recent() {
        List<String> l = new ArrayList<>(Arrays.asList(prefs.getString("recent", "").split("\n")));
        l.remove("");
        return l;
    }

    void pick(Choice choice) {
        screen = 1;
        request++;
        handler.removeCallbacks(refresh);
        LinearLayout l = column(null, WHITE, 0);
        l.setPadding(side(), side(), side(), side());
        EditText input = new EditText(this);
        input.setHint("Typ station");
        input.setTextColor(INK);
        input.setHintTextColor(GREY);
        input.setSingleLine();
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        l.addView(input);
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = column(null, WHITE, 0);
        scroll.addView(list);
        l.addView(scroll);
        setContentView(l);

        List<String> favs = new ArrayList<>(), recent = recent();
        for (String f : favorites()) favs.add(f.split("\\|", 2)[1]);
        List<String> all = new ArrayList<>(stations);
        Collections.sort(all, (a, b) -> Double.compare(busyness(b), busyness(a)));
        List<String> found = new ArrayList<>();
        Choice chosen = name -> {
            List<String> r = recent();
            r.remove(name);
            r.add(0, name);
            prefs.edit().putString("recent", TextUtils.join("\n", r.subList(0, Math.min(6, r.size())))).apply();
            choice.chosen(name);
        };
        Runnable filter = () -> {
            list.removeAllViews();
            found.clear();
            String q = norm(input.getText().toString());
            if (q.isEmpty()) {
                section(list, "Favorieten", favs, found, chosen);
                section(list, "Recent", recent, found, chosen);
                section(list, "Drukke stations", all.subList(0, Math.min(15, all.size())), found, chosen);
                return;
            }
            List<String> first = new ArrayList<>(), starts = new ArrayList<>(), rest = new ArrayList<>();
            for (String name : all) {
                String hay = hays.get(name);
                if (hay == null) hays.put(name, hay = " " + norm(name + " " + aliases.get(ids.get(name))));
                if (!hay.contains(q)) continue;
                if (!hay.contains(" " + q)) rest.add(name);
                else if (favs.contains(name) || recent.contains(name)) first.add(name);
                else starts.add(name);
            }
            // Centraal eerst
            Collections.sort(starts, (a, b) -> Boolean.compare(b.endsWith("Centraal"), a.endsWith("Centraal")));
            first.addAll(starts);
            first.addAll(rest);
            section(list, "", first.subList(0, Math.min(25, first.size())), found, chosen);
        };
        filter.run();
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { filter.run(); }
            public void afterTextChanged(Editable e) {}
        });
        input.setOnEditorActionListener((v, action, event) -> {
            ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(input.getWindowToken(), 0);
            filter.run();
            return true;
        });
    }
    void section(LinearLayout list, String title, List<String> names, List<String> found, Choice chosen) {
        boolean head = false;
        for (String name : names) {
            if (found.contains(name)) continue;
            if (!head && !title.isEmpty()) {
                text(list, title, 11, BLUE).setPadding(0, dp(10), 0, dp(2));
                head = true;
            }
            found.add(name);
            TextView t = text(list, name, 15, INK);
            t.setPadding(dp(4), dp(10), dp(4), dp(10));
            t.setOnClickListener(v -> chosen.chosen(name));
        }
    }

    void timeScreen() {
        if (when == null) when = Calendar.getInstance();
        LinearLayout l = page(1);
        header(l, format("EEE d MMM, HH:mm", when.getTime()));
        int[] units = {Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.DATE}, steps = {1, 5, 1};
        String[] names = {"uur", "5 min", "dag"};
        for (int i = 0; i < 3; i++) {
            int unit = units[i], step = steps[i];
            LinearLayout r = row(l);
            weight(chip(r, "− " + names[i], WHITE, BLUE, () -> { when.add(unit, -step); timeScreen(); }), 1);
            weight(chip(r, "+ " + names[i], WHITE, BLUE, () -> { when.add(unit, step); timeScreen(); }), 1);
        }
        chip(l, arriveBy ? "Aankomsttijd" : "Vertrektijd", PALE, INK, () -> { arriveBy = !arriveBy; timeScreen(); });
        chip(l, "Nu", WHITE, BLUE, () -> { when = null; arriveBy = false; home(); });
        chip(l, "OK", BLUE, WHITE, this::home);
    }

    // ---------- treinopties ----------
    void search() {
        if (from.isEmpty() || to.isEmpty() || from.equals(to)) { home(); return; }
        prefs.edit().putString("from", from).putString("to", to).apply();
        LinearLayout l = page(2);
        routeCard(header(l, "Wat zoek je?"), this::search);
        results = column(l, BG, 0);
        text(results, "Laden…", 14, INK).setGravity(Gravity.CENTER);
        updated = null;
        File f = saved(query());
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < 30 * 60000) {
            savedAt = f.lastModified();
            try { showList(new JSONObject(read(f))); } catch (IOException | JSONException ignored) {}
        }
        handler.post(refresh);
    }

    String query() {
        String q = "connections?from=" + encode(from) + "&to=" + encode(to) + "&timesel=" + (arriveBy ? "arrival" : "departure") + "&typeOfTransport=no_international_trains";
        if (when != null) q += "&date=" + format("ddMMyy", when.getTime()) + "&time=" + format("HHmm", when.getTime());
        return q;
    }

    void load() {
        fetch(query(), request, this::showList, () -> {
            if (updated != null) updated.setText("Mislukt, tik opnieuw (" + lastError + ")");
            else failed(results, this::search);
        });
    }

    void showList(JSONObject o) throws JSONException {
            JSONArray all = o.getJSONArray("connection"), list = new JSONArray();
            for (int i = 0; i < all.length(); i++)
                if (!highSpeed(all.getJSONObject(i))) list.put(all.getJSONObject(i));
            listTime = savedAt == 0 ? System.currentTimeMillis() : savedAt;
            results.removeAllViews();
            updated = chip(results, (savedAt == 0 ? "↻ Bijgewerkt om " + format("HH:mm", new Date())
                : "⚠ Oude info van " + format("HH:mm", new Date(savedAt)) + " ↻"), PALE, INK, () -> {
                updated.setText("Vernieuwen…");
                load();
            });
            if (all.length() == 0) return;
            // grenzen uit alle resultaten, zodat Vroeger/Later ook werkt als alles weggefilterd is
            long first = all.getJSONObject(0).getJSONObject("departure").getLong("time");
            long last = all.getJSONObject(all.length() - 1).getJSONObject("departure").getLong("time");
            chip(results, "︿ Vroeger", BG, BLUE, () -> shift(first - 3600));
            for (int i = 0; i < list.length(); i++) card(list.getJSONObject(i));
            chip(results, "﹀ Later", BG, BLUE, () -> shift(last + 60));
    }
    /** Zit er een ICE, TGV, Thalys of Eurostar in deze verbinding? */
    static boolean highSpeed(JSONObject c) throws JSONException {
        List<JSONObject> legs = new ArrayList<>();
        legs.add(c.getJSONObject("departure"));
        JSONObject vias = c.optJSONObject("vias");
        if (vias != null) {
            JSONArray v = vias.getJSONArray("via");
            for (int i = 0; i < v.length(); i++) legs.add(v.getJSONObject(i).getJSONObject("departure"));
        }
        for (JSONObject d : legs)
            if (trainName(d).matches("(ICE|TGV|THA|EST|EUR).*")) return true;
        return false;
    }
    void shift(long seconds) {
        when = Calendar.getInstance();
        when.setTimeInMillis(seconds * 1000);
        arriveBy = false;
        search();
    }

    static int trainColor(String train) {
        if (train.startsWith("IC")) return 0xFF34508F;
        if (train.startsWith("S")) return 0xFFF5B800;
        if (train.startsWith("L")) return 0xFF3D8FCB;
        return 0xFF6B7683;
    }
    static String trainName(JSONObject d) {
        JSONObject info = d.optJSONObject("vehicleinfo");
        String id = d.optString("vehicle");
        return info == null ? id.substring(id.lastIndexOf('.') + 1) : info.optString("shortname", id);
    }
    /** Bolletje met een trein, of een S voor S-treinen. */
    void badge(Canvas c, Paint p, float x, float y, float r, String train) {
        p.setColor(trainColor(train));
        c.drawCircle(x, y, r, p);
        if (train.startsWith("S")) {
            p.setColor(INK);
            p.setTextSize(r * 1.5f);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            c.drawText("S", x, y + r * 0.53f, p);
            return;
        }
        float u = r / 9f;
        p.setColor(WHITE);
        c.drawRoundRect(x - 4 * u, y - 5 * u, x + 4 * u, y + 3 * u, 2 * u, 2 * u, p);
        c.drawCircle(x - 3 * u, y + 5 * u, u, p);
        c.drawCircle(x + 3 * u, y + 5 * u, u, p);
        p.setColor(trainColor(train));
        c.drawRect(x - 3 * u, y - 3 * u, x + 3 * u, y, p);
    }
    /** Een stuk lijn per trein, met een bolletje waar je (over)stapt. */
    class Legs extends View {
        final List<String> trains;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Legs(List<String> trains) { super(Main.this); this.trains = trains; }
        @Override protected void onDraw(Canvas c) {
            float r = dp(7), y = getHeight() / 2f, step = (getWidth() - r) / trains.size();
            for (int i = 0; i < trains.size(); i++) {
                p.setColor(trainColor(trains.get(i)));
                c.drawRect(r + i * step, y - dp(2), r + (i + 1) * step, y + dp(2), p);
            }
            for (int i = 0; i < trains.size(); i++) badge(c, p, r + i * step, y, r, trains.get(i));
        }
    }

    void card(JSONObject c) throws JSONException {
        JSONObject d = c.getJSONObject("departure"), a = c.getJSONObject("arrival");
        JSONObject vias = c.optJSONObject("vias");
        int changes = vias == null ? 0 : vias.getJSONArray("via").length();
        LinearLayout card = column(results, WHITE, 0);
        ((LinearLayout.LayoutParams) card.getLayoutParams()).bottomMargin = dp(5);
        pad(card, 8, 8);
        if (d.optInt("canceled") == 1 || a.optInt("canceled") == 1) text(card, "AFGESCHAFT", 13, RED);
        LinearLayout r = row(card);
        text(r, clock(d.getLong("time")), 14, INK);
        List<String> trains = new ArrayList<>();
        trains.add(trainName(d));
        for (int i = 0; i < changes; i++) trains.add(trainName(vias.getJSONArray("via").getJSONObject(i).getJSONObject("departure")));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(20), 1);
        lp.setMargins(dp(4), 0, dp(4), 0);
        r.addView(new Legs(trains), lp);
        text(r, clock(a.getLong("time")), 14, INK);
        LinearLayout delays = row(card);
        weight(text(delays, delay(d), 12, RED), 1);
        text(delays, delay(a), 12, RED);
        LinearLayout info = row(card);
        weight(platform(info, d, 11, INK, ""), 1);
        int min = c.optInt("duration") / 60;
        text(info, (min >= 60 ? min / 60 + " u " : "") + min % 60 + " min"
            + (changes == 0 ? "" : ", " + changes + (changes == 1 ? " overstap" : " overstappen")), 10, GREY);
        platformWarning(card, d, 11);
        card.setOnClickListener(v -> details(c));
    }

    // ---------- spoorwijziging ----------
    static boolean changed(JSONObject o) {
        JSONObject p = o.optJSONObject("platforminfo");
        return p != null && "0".equals(p.optString("normal"));
    }
    /** Spoornummer, in het rood als het gewijzigd is. */
    TextView platform(ViewGroup p, JSONObject o, int size, int color, String extra) {
        TextView t = text(p, "Spoor " + o.optString("platform", "?") + extra, size, changed(o) ? RED : color);
        if (changed(o)) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    void platformWarning(ViewGroup p, JSONObject o, int size) {
        if (changed(o)) text(p, "⚠ Spoorwijziging", size, 0xFFC24E12);
    }

    // ---------- reisdetails ----------
    /** Tekent de lijn met opstap-, tussen- en afstappunten. Lijn: 0 geen, 1 vol, 2 stippel. */
    class Rail extends View {
        final int above, mark, below;   // mark: 0 geen, 1 opstappen, 2 afstappen, 3 tussenstop
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int color = legColor;
        String train = "";
        Rail(int above, int mark, int below) { super(Main.this); this.above = above; this.mark = mark; this.below = below; }
        void line(Canvas c, int type, float from, float until) {
            float x = getWidth() / 2f;
            if (type == 1) { p.setColor(color); c.drawRect(x - dp(1), from, x + dp(1), until, p); }
            if (type == 2) {
                p.setColor(INK);
                for (float y = from + dp(2); y < until; y += dp(7)) c.drawRect(x - dp(1), y, x + dp(1), Math.min(y + dp(4), until), p);
            }
        }
        @Override protected void onDraw(Canvas c) {
            float x = getWidth() / 2f, y = dp(10);
            line(c, above, 0, mark == 0 ? getHeight() / 2f : y);
            line(c, below, mark == 0 ? getHeight() / 2f : y, getHeight());
            if (mark == 0) return;
            if (mark == 1) { badge(c, p, x, y, dp(9), train); return; }
            float r = dp(mark == 2 ? 7 : 5);
            p.setColor(color);
            c.drawCircle(x, y, r, p);
            p.setColor(WHITE);
            c.drawCircle(x, y, r - dp(2), p);
        }
    }

    /** Een rij: tijd | lijn | inhoud. Geeft de inhoudskolom terug. */
    LinearLayout node(ViewGroup parent, String time, boolean late, int above, int mark, int below) {
        LinearLayout r = new LinearLayout(this);
        parent.addView(r, new LinearLayout.LayoutParams(-1, -2));
        TextView t = text(r, time, 13, late ? RED : INK);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(42), -2));
        Rail rail = new Rail(above, mark, below);
        rail.train = legTrain;
        r.addView(rail, new LinearLayout.LayoutParams(dp(24), -1));
        LinearLayout content = column(null, WHITE, 0);
        r.addView(content, new LinearLayout.LayoutParams(0, -2, 1));
        return content;
    }
    TextView link(ViewGroup p, String s) {
        TextView t = text(p, s, 12, BLUE);
        t.setPadding(0, dp(9), 0, dp(9));
        return t;
    }
    String timed(long time, String delay) { return clock(time) + (delay.isEmpty() ? "" : "\n" + delay); }

    void details(JSONObject c) {
        current = c;
        LinearLayout l = page(3);
        header(l, "‹ Reisdetails").setOnClickListener(v -> search());
        LinearLayout body = column(l, WHITE, 0);
        body.setPadding(side() / 2, dp(12), side() / 2, dp(16));
        text(body, "Info van " + format("HH:mm", new Date(listTime)), 11, GREY).setPadding(0, 0, 0, dp(8));
        try {
            JSONObject vias = c.optJSONObject("vias"), dep = c.getJSONObject("departure"), end = c.getJSONObject("arrival");
            JSONArray v = vias == null ? new JSONArray() : vias.getJSONArray("via");
            for (int i = 0; i < v.length(); i++) {
                JSONObject x = v.getJSONObject(i), in = x.getJSONObject("arrival"), out = x.getJSONObject("departure");
                String station = x.getString("station");
                leg(body, dep, in, station, true);
                long wait = (out.getLong("time") + out.optInt("delay") - in.getLong("time") - in.optInt("delay")) / 60;
                TextView w = text(node(body, "", false, 2, 0, 2), "Overstaptijd " + wait + " min", 12, INK);
                w.setPadding(0, dp(18), 0, dp(22));
                dep = out;
                dep.put("station", station);
                dep.put("stationinfo", x.getJSONObject("stationinfo"));
            }
            leg(body, dep, end, end.getString("station"), false);
        } catch (JSONException e) { error(); }
    }

    void leg(LinearLayout body, JSONObject d, JSONObject a, String arrivalName, boolean transfer) throws JSONException {
        String id = d.getString("vehicle");
        JSONObject info = d.optJSONObject("vehicleinfo"), dir = d.optJSONObject("direction");
        String train = info == null ? id : info.optString("shortname", id);
        String start = d.getJSONObject("stationinfo").getString("id"), end = a.getJSONObject("stationinfo").getString("id");
        long time = d.getLong("time");
        int color = trainColor(train);
        legColor = color;
        legTrain = train;

        LinearLayout from = node(body, timed(time, delay(d)), !delay(d).isEmpty(), 0, 1, 1);
        text(from, d.getString("station"), 14, INK);
        platform(from, d, 12, GREY, "");
        platformWarning(from, d, 12);
        link(from, train + (dir == null ? "" : " naar " + dir.optString("name")) + " ›")
            .setOnClickListener(v -> route(id, train, time, start, end));
        TextView comp = link(from, "Treinsamenstelling ﹀");
        LinearLayout compList = column(from, WHITE, 0);
        comp.setOnClickListener(v -> {
            if (compList.getChildCount() > 0) {
                compList.removeAllViews();
                comp.setText("Treinsamenstelling ﹀");
            } else {
                text(compList, "Laden…", 11, GREY);
                comp.setText("Treinsamenstelling ︿");
                composition(compList, id, time);
            }
        });
        JSONObject known = d.optJSONObject("stops");
        JSONArray halts = known == null ? null : known.optJSONArray("stop");
        String label = halts == null ? "Tussenstops" : "Tussenstops (" + halts.length() + ")";
        TextView toggle = link(from, label + " ﹀");
        LinearLayout stops = column(body, WHITE, 0);
        toggle.setOnClickListener(v -> {
            if (stops.getChildCount() > 0) {
                stops.removeAllViews();
                toggle.setText(toggle.getText().toString().replace("︿", "﹀"));
                return;
            }
            legColor = color;
            if (halts != null) {
                for (int i = 0; i < halts.length(); i++) {
                    JSONObject x = halts.optJSONObject(i);
                    LinearLayout n = node(stops, clock(x.optLong("scheduledArrivalTime")), false, 1, 3, 1);
                    text(n, x.optString("station"), 13, INK).setPadding(0, 0, 0, dp(14));
                }
                if (halts.length() == 0) node(stops, "", false, 1, 0, 1);
                toggle.setText(label + " ︿");
                return;
            }
            text(node(stops, "", false, 1, 0, 1), "Laden…", 11, GREY);
            toggle.setText("Tussenstops ︿");
            fetch(vehicle(id, time), request, o -> {
                if (stops.getChildCount() == 0) return;
                JSONArray s = o.getJSONObject("stops").getJSONArray("stop");
                stops.removeAllViews();
                legColor = color;
                oldWarning(stops);
                boolean inside = false;
                int count = 0;
                for (int i = 0; i < s.length(); i++) {
                    JSONObject x = s.getJSONObject(i);
                    String station = x.getJSONObject("stationinfo").getString("id");
                    if (inside && station.equals(end)) break;
                    if (inside) {
                        LinearLayout n = node(stops, clock(x.getLong("time")), false, 1, 3, 1);
                        text(n, x.getString("station"), 13, INK).setPadding(0, 0, 0, dp(14));
                        count++;
                    }
                    if (station.equals(start)) inside = true;
                }
                if (count == 0) node(stops, "", false, 1, 0, 1);
                toggle.setText("Tussenstops (" + count + ") ︿");
            }, () -> { if (stops.getChildCount() > 0) failed(stops, () -> { stops.removeAllViews(); toggle.performClick(); }); });
        });
        LinearLayout to = node(body, timed(a.getLong("time"), delay(a)), !delay(a).isEmpty(), 1, 2, transfer ? 2 : 0);
        text(to, arrivalName, 14, INK);
        platform(to, a, 12, GREY, "");
        platformWarning(to, a, 12);
    }

    String vehicle(String id, long time) { return "vehicle?id=" + encode(id) + "&date=" + format("ddMMyy", new Date(time * 1000)); }

    /** Volledig traject van een trein, van vertrek tot eindpunt. */
    void route(String id, String train, long time, String start, String end) {
        LinearLayout l = page(4);
        header(l, "‹ " + train).setOnClickListener(v -> details(current));
        LinearLayout body = column(l, WHITE, 0);
        body.setPadding(side() / 2, dp(12), side() / 2, dp(16));
        text(body, "Laden…", 13, INK);
        fetch(vehicle(id, time), request, o -> {
            JSONArray s = o.getJSONObject("stops").getJSONArray("stop");
            body.removeAllViews();
            legColor = trainColor(train);
            legTrain = train;
            oldWarning(body);
            boolean riding = false;
            for (int i = 0; i < s.length(); i++) {
                JSONObject x = s.getJSONObject(i);
                String station = x.getJSONObject("stationinfo").getString("id");
                boolean on = station.equals(start), off = riding && station.equals(end);
                int mark = on ? 1 : off ? 2 : 3;
                LinearLayout n = node(body, timed(x.getLong("time"), delay(x)), !delay(x).isEmpty(),
                    i == 0 ? 0 : 1, mark, i == s.length() - 1 ? 0 : 1);
                TextView name = text(n, x.getString("station") + (on ? "\nOpstappen" : off ? "\nAfstappen" : ""), 13, INK);
                if (on || off) name.setTypeface(Typeface.DEFAULT_BOLD);
                platform(n, x, 11, GREY, x.optInt("canceled") == 1 ? " · AFGESCHAFT" : "");
                platformWarning(n, x, 11);
                n.setPadding(0, 0, 0, dp(14));
                if (on) riding = true;
                if (off) riding = false;
            }
        }, () -> failed(body, () -> route(id, train, time, start, end)));
    }

    void composition(LinearLayout list, String id, long time) {
        fetch("composition?id=" + encode(id) + "&date=" + format("ddMMyy", new Date(time * 1000)), request, o -> {
            if (list.getChildCount() == 0) return;
            JSONArray seg = o.getJSONObject("composition").getJSONObject("segments").getJSONArray("segment");
            JSONArray u = seg.getJSONObject(0).getJSONObject("composition").getJSONObject("units").getJSONArray("unit");
            list.removeAllViews();
            oldWarning(list);
            for (int i = 0; i < u.length(); i++) {
                JSONObject x = u.getJSONObject(i), m = x.optJSONObject("materialType");
                String s = (i + 1) + ". " + (m == null ? "rijtuig" : m.optString("parent_type"));
                if (x.optInt("seatsFirstClass") > 0) s += " · 1e klas";
                if (x.optString("hasBikeSection").matches("1|true")) s += " · fiets";
                if (x.optString("hasToilets").matches("1|true")) s += " · wc";
                text(list, s, 11, INK);
            }
        }, () -> { if (list.getChildCount() > 0) failed(list, () -> composition(list, id, time)); });
    }

    // ---------- hulp ----------
    String clock(long seconds) { return format("HH:mm", new Date(seconds * 1000)); }
    String delay(JSONObject o) { int m = o.optInt("delay") / 60; return m > 0 ? "+" + m : ""; }
    List<String> favorites() {
        List<String> l = new ArrayList<>();
        for (String s : prefs.getString("fav", "").split("\n"))
            if (!s.isEmpty()) l.add(s.contains("|") ? s : s + "|" + s);
        return l;
    }
    void saveFavorites(List<String> l) { prefs.edit().putString("fav", TextUtils.join("\n", l)).apply(); }
    void parseStations(JSONObject o) throws JSONException {
        JSONArray a = o.optJSONArray("station");
        if (a == null) return;
        stations.clear();
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.getJSONObject(i);
            String name = x.getString("name"), id = x.getString("id");
            stations.add(name);
            ids.put(name, id.substring(id.lastIndexOf('.') + 1));
        }
    }
    static String format(String p, Date d) { return new SimpleDateFormat(p, new Locale("nl", "BE")).format(d); }
    static String encode(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { return s; }
    }
    void oldWarning(ViewGroup box) {
        if (savedAt != 0) text(box, "⚠ Offline, info van " + format("HH:mm", new Date(savedAt)), 11, RED);
    }
    void failed(LinearLayout box, Runnable again) {
        box.removeAllViews();
        String why = lastError.equals("HTTP 404") ? "Niet beschikbaar" : "Mislukt (" + lastError + ")";
        link(box, why + " · tik om opnieuw").setOnClickListener(v -> again.run());
    }
    /** Houdt minstens 0,4 s tussen twee aanvragen (iRail laat er 3 per seconde toe). */
    void pace() {
        long wait;
        synchronized (this) {
            long now = SystemClock.elapsedRealtime();
            wait = Math.max(0, nextCall - now);
            nextCall = now + wait + 400;
        }
        SystemClock.sleep(wait);
    }
    String download(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", "TreinWear/4.0 (persoonlijke horloge-app)");
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                for (String line; (line = r.readLine()) != null; ) sb.append(line).append('\n');
            }
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }
    void fetch(String path, int token, Reply reply) { fetch(path, token, reply, this::error); }
    /** token -1: altijd verwerken; anders enkel als het scherm nog hetzelfde is. */
    void fetch(String path, int token, Reply reply, Runnable fail) {
        boolean[] done = {false};
        handler.postDelayed(() -> {
            if (done[0] || token == -1 || token != request) return;
            lastError = "te traag";
            fail.run();
        }, 12000);
        File file = saved(path);
        long age = System.currentTimeMillis() - file.lastModified();
        pool.execute(() -> {
            String body = null, problem = "geen verbinding";
            long from = 0;
            for (int attempt = 0; body == null && attempt < 3; attempt++) {
                if (token != -1 && token != request) return;
                pace();
                try {
                    body = download("https://api.irail.be/v1/" + path + "&format=json&lang=nl");
                    write(file, body);
                } catch (IOException e) {
                    if (e.getMessage() != null && e.getMessage().startsWith("HTTP")) problem = e.getMessage();
                    if (problem.equals("HTTP 404")) break;
                    SystemClock.sleep(1000 * (attempt + 1));
                }
            }
            if (body == null && file.exists() && age < 12 * 3600000) {
                try { body = read(file); from = file.lastModified(); } catch (IOException ignored) {}
            }
            String result = body, why = problem;
            long stamp = from;
            runOnUiThread(() -> {
                done[0] = true;
                if (token != -1 && token != request) return;
                lastError = why;
                savedAt = stamp;
                if (result == null) { fail.run(); return; }
                try { reply.got(new JSONObject(result)); }
                catch (JSONException e) { lastError = "onleesbaar antwoord"; fail.run(); }
            });
        });
    }
    File saved(String path) { return new File(getCacheDir(), "c" + path.hashCode()); }
    static String read(File f) throws IOException {
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
            byte[] data = new byte[(int) f.length()];
            in.readFully(data);
            return new String(data, "UTF-8");
        }
    }
    static void write(File f, String s) {
        try (FileOutputStream out = new FileOutputStream(f)) { out.write(s.getBytes("UTF-8")); }
        catch (IOException ignored) {}
    }
    void error() { Toast.makeText(this, "Ophalen mislukt", Toast.LENGTH_LONG).show(); }
}
