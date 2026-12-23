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
    static final int BLUE = 0xFF0B5FA5, PALE = 0xFFD6E7F5, BG = 0xFFF2F6FA, WHITE = 0xFFFFFFFF,
        INK = 0xFF101820, GREY = 0xFF5F6770, GREEN = 0xFF23805A, RED = 0xFFD0101C;
    SharedPreferences prefs;
    final Handler handler = new Handler(Looper.getMainLooper());
    final List<String> stations = new ArrayList<>();
    String from = "", to = "";
    Calendar when;
    boolean arriveBy;
    int screen, request;   // 0 start, 1 overige, 2 resultaten, 3 details
    LinearLayout results;
    final Runnable refresh = new Runnable() { public void run() { load(); handler.postDelayed(this, 60000); } };

    interface Reply { void got(JSONObject o) throws JSONException; }
    interface Choice { void chosen(String s); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("trein", 0);
        from = prefs.getString("from", "");
        to = prefs.getString("to", "");
        try { parseStations(new JSONObject(prefs.getString("stations", "{}"))); } catch (JSONException ignored) {}
        fetch("stations/?", -1, o -> { prefs.edit().putString("stations", o.toString()).apply(); parseStations(o); });
        home();
    }
    @Override protected void onPause() { super.onPause(); handler.removeCallbacks(refresh); }
    @Override protected void onResume() { super.onResume(); if (screen == 2) { handler.removeCallbacks(refresh); handler.post(refresh); } }
    @Override public void onBackPressed() {
        if (screen == 3) search(); else if (screen != 0) home(); else super.onBackPressed();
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
                TextView t = text(this, f[0] + "  ⋮", 12, INK);
                t.setBackground(box(WHITE, BLUE, 0));
                t.setGravity(Gravity.CENTER_VERTICAL);
                t.setPadding(dp(6), 0, dp(4), 0);
                GridLayout.LayoutParams p = new GridLayout.LayoutParams();
                p.width = width;
                p.height = dp(46);
                p.setMargins(dp(2), dp(2), dp(2), dp(2));
                t.setLayoutParams(p);
                tiles.add(t);
                Runnable start = () -> {
                    source = n;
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
                        paintTiles();
                        if (a == MotionEvent.ACTION_UP) {
                            if (s >= 0 && d >= 0) {
                                from = favs.get(s).split("\\|", 2)[1];
                                to = favs.get(d).split("\\|", 2)[1];
                                when = null;
                                arriveBy = false;
                                search();
                            } else if (s < 0 && Math.hypot(x - down[0], y - down[1]) <= dp(10)) {
                                if (e.getX() > t.getWidth() * 0.7f) edit(n);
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
        l.addView(input);
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = column(null, WHITE, 0);
        scroll.addView(list);
        l.addView(scroll);
        setContentView(l);
        List<String> all = new ArrayList<>(stations);
        Collections.sort(all, (a, b) -> {
            int d = prefs.getInt("u_" + b, 0) - prefs.getInt("u_" + a, 0);
            return d != 0 ? d : a.compareTo(b);
        });
        Runnable filter = () -> {
            list.removeAllViews();
            String q = input.getText().toString().toLowerCase();
            for (String s : all) {
                if (!s.toLowerCase().contains(q)) continue;
                TextView t = text(list, s, 15, INK);
                t.setPadding(dp(4), dp(10), dp(4), dp(10));
                t.setOnClickListener(v -> {
                    prefs.edit().putInt("u_" + s, prefs.getInt("u_" + s, 0) + 1).apply();
                    choice.chosen(s);
                });
                if (list.getChildCount() >= 30) break;
            }
        };
        filter.run();
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { filter.run(); }
            public void afterTextChanged(Editable e) {}
        });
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
        handler.post(refresh);
    }

    void load() {
        String q = "connections/?from=" + encode(from) + "&to=" + encode(to) + "&timesel=" + (arriveBy ? "arrival" : "departure");
        if (when != null) q += "&date=" + format("ddMMyy", when.getTime()) + "&time=" + format("HHmm", when.getTime());
        fetch(q, request, o -> {
            JSONArray list = o.getJSONArray("connection");
            results.removeAllViews();
            TextView up = text(results, "Bijgewerkt om " + format("HH:mm", new Date()) + "  ↻", 12, INK);
            up.setBackgroundColor(PALE);
            pad(up, 8, 8);
            up.setOnClickListener(v -> load());
            if (list.length() == 0) return;
            long first = list.getJSONObject(0).getJSONObject("departure").getLong("time");
            long last = list.getJSONObject(list.length() - 1).getJSONObject("departure").getLong("time");
            chip(results, "︿ Vroeger", BG, BLUE, () -> shift(first - 3600));
            for (int i = 0; i < list.length(); i++) card(list.getJSONObject(i));
            chip(results, "﹀ Later", BG, BLUE, () -> shift(last + 60));
        });
    }
    void shift(long seconds) {
        when = Calendar.getInstance();
        when.setTimeInMillis(seconds * 1000);
        arriveBy = false;
        search();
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
        text(r, clock(d.getLong("time")), 15, INK);
        weight(text(r, " ●━━━━ ", 12, BLUE), 1);
        ((TextView) r.getChildAt(1)).setGravity(Gravity.CENTER);
        text(r, clock(a.getLong("time")), 15, INK);
        LinearLayout delays = row(card);
        weight(text(delays, delay(d), 12, RED), 1);
        text(delays, delay(a), 12, RED);
        LinearLayout info = row(card);
        weight(text(info, "Spoor " + d.optString("platform", "?") + (changes > 0 ? " · " + changes + "× over" : ""), 11, INK), 1);
        text(info, c.optInt("duration") / 60 + " min", 11, GREY);
        card.setOnClickListener(v -> details(c));
    }

    // ---------- reisdetails ----------
    void details(JSONObject c) {
        LinearLayout l = page(3);
        header(l, "‹ Reisdetails").setOnClickListener(v -> search());
        LinearLayout body = column(l, WHITE, 0);
        pad(body, 8, 16);
        try {
            JSONObject vias = c.optJSONObject("vias");
            JSONObject dep = c.getJSONObject("departure");
            if (vias != null) {
                JSONArray v = vias.getJSONArray("via");
                for (int i = 0; i < v.length(); i++) {
                    JSONObject x = v.getJSONObject(i);
                    leg(body, dep, x.getJSONObject("arrival"), x.getString("station"));
                    dep = x.getJSONObject("departure");
                    dep.put("station", x.getString("station"));
                    dep.put("stationinfo", x.getJSONObject("stationinfo"));
                    text(body, "⇄ Overstappen", 12, GREY);
                }
            }
            leg(body, dep, c.getJSONObject("arrival"), c.getJSONObject("arrival").getString("station"));
        } catch (JSONException e) { error(); }
    }

    void stop(ViewGroup p, long time, String delay, String name, String platform) {
        LinearLayout r = row(p);
        r.setGravity(Gravity.TOP);
        TextView t = text(r, clock(time) + (delay.isEmpty() ? "" : "\n" + delay), 13, delay.isEmpty() ? INK : RED);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(48), -2));
        text(r, "○ ", 13, BLUE);
        text(r, name + (platform.isEmpty() ? "" : "\nSpoor " + platform), 13, INK);
    }

    void leg(LinearLayout body, JSONObject d, JSONObject a, String arrivalName) throws JSONException {
        String id = d.getString("vehicle");
        JSONObject info = d.optJSONObject("vehicleinfo"), dir = d.optJSONObject("direction");
        String train = info == null ? id : info.optString("shortname", id);
        stop(body, d.getLong("time"), delay(d), d.getString("station"), d.optString("platform", "?"));
        LinearLayout extra = column(body, WHITE, 0);
        extra.setPadding(dp(56), 0, 0, dp(6));
        text(extra, train + (dir == null ? "" : " naar " + dir.optString("name")), 11, BLUE);
        TextView comp = text(extra, "Treinsamenstelling ›", 12, BLUE);
        comp.setPadding(0, dp(8), 0, dp(8));
        LinearLayout compList = column(extra, WHITE, 0);
        comp.setOnClickListener(v -> composition(compList, id));
        TextView toggle = text(extra, "Tussenstops ﹀", 12, BLUE);
        toggle.setPadding(0, dp(8), 0, dp(8));
        LinearLayout stops = column(body, WHITE, 0);
        String start = d.getJSONObject("stationinfo").getString("id"), end = a.getJSONObject("stationinfo").getString("id");
        long time = d.getLong("time");
        toggle.setOnClickListener(v -> {
            if (stops.getChildCount() > 0) { stops.removeAllViews(); return; }
            fetch("vehicle/?id=" + encode(id) + "&date=" + format("ddMMyy", new Date(time * 1000)), request, o -> {
                JSONArray s = o.getJSONObject("stops").getJSONArray("stop");
                stops.removeAllViews();
                boolean inside = false;
                int count = 0;
                for (int i = 0; i < s.length(); i++) {
                    JSONObject x = s.getJSONObject(i);
                    String station = x.getJSONObject("stationinfo").getString("id");
                    if (station.equals(end)) break;
                    if (inside) { stop(stops, x.getLong("time"), "", x.getString("station"), ""); count++; }
                    if (station.equals(start)) inside = true;
                }
                toggle.setText("Tussenstops (" + count + ") ︿");
            });
        });
        stop(body, a.getLong("time"), delay(a), arrivalName, a.optString("platform", "?"));
    }

    void composition(LinearLayout list, String id) {
        fetch("composition/?id=" + encode(id), request, o -> {
            JSONArray seg = o.getJSONObject("composition").getJSONObject("segments").getJSONArray("segment");
            JSONArray u = seg.getJSONObject(0).getJSONObject("composition").getJSONObject("units").getJSONArray("unit");
            list.removeAllViews();
            for (int i = 0; i < u.length(); i++) {
                JSONObject x = u.getJSONObject(i), m = x.optJSONObject("materialType");
                String s = (i + 1) + ". " + (m == null ? "rijtuig" : m.optString("parent_type"));
                if (x.optInt("seatsFirstClass") > 0) s += " · 1e klas";
                if (x.optString("hasBikeSection").matches("1|true")) s += " · fiets";
                if (x.optString("hasToilets").matches("1|true")) s += " · wc";
                text(list, s, 11, INK);
            }
        });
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
        for (int i = 0; i < a.length(); i++) stations.add(a.getJSONObject(i).getString("name"));
    }
    static String format(String p, Date d) { return new SimpleDateFormat(p, new Locale("nl", "BE")).format(d); }
    static String encode(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { return s; }
    }
    /** token -1: altijd verwerken; anders enkel als het scherm nog hetzelfde is. */
    void fetch(String path, int token, Reply reply) {
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL("https://api.irail.be/" + path + "&format=json&lang=nl").openConnection();
                c.setRequestProperty("User-Agent", "TreinWear/2.0");
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                    for (String line; (line = r.readLine()) != null; ) sb.append(line);
                }
                runOnUiThread(() -> {
                    if (token != -1 && token != request) return;
                    try { reply.got(new JSONObject(sb.toString())); } catch (JSONException e) { error(); }
                });
            } catch (IOException e) {
                runOnUiThread(() -> { if (token == request) error(); });
            }
        }).start();
    }
    void error() { Toast.makeText(this, "Ophalen mislukt", Toast.LENGTH_LONG).show(); }
}
