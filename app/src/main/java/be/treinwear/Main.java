package be.treinwear;

import android.app.Activity;
import android.content.ClipData;
import android.content.SharedPreferences;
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
    static final String API = "https://api.irail.be/";
    static final String[] POPULAR = {"Brussel-Zuid","Brussel-Centraal","Brussel-Noord","Antwerpen-Centraal",
        "Gent-Sint-Pieters","Leuven","Mechelen","Tienen"};
    SharedPreferences prefs;
    final Handler handler = new Handler(Looper.getMainLooper());
    final List<String> stations = new ArrayList<>();
    String from = "", to = "";
    Calendar when;               // null = nu
    boolean arriveBy;
    int screen, request;         // 0 start, 1 andere schermen, 2 resultaten
    LinearLayout results;
    final Runnable refresh = new Runnable() { public void run() { load(); handler.postDelayed(this, 60000); } };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("trein", 0);
        from = prefs.getString("from", "");
        to = prefs.getString("to", "");
        parseStations(prefs.getString("stations", ""));
        fetch("stations/?", json -> { prefs.edit().putString("stations", json).apply(); parseStations(json); });
        home();
    }
    @Override protected void onPause() { super.onPause(); handler.removeCallbacks(refresh); }
    @Override protected void onResume() { super.onResume(); if (screen == 2) handler.post(refresh); }
    @Override public void onBackPressed() { if (screen != 0) home(); else super.onBackPressed(); }

    // ---------- schermen ----------
    LinearLayout page(int s) {
        screen = s;
        request++;
        handler.removeCallbacks(refresh);
        ScrollView scroll = new ScrollView(this);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int side = getResources().getDisplayMetrics().widthPixels / 12;
        l.setPadding(side, side * 2, side, side * 3);
        scroll.addView(l);
        setContentView(scroll);
        return l;
    }
    Button button(LinearLayout l, String text, Runnable click) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(v -> click.run());
        l.addView(b);
        return b;
    }
    TextView text(LinearLayout l, String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setPadding(0, 8, 0, 8);
        l.addView(t);
        return t;
    }

    void home() {
        LinearLayout l = page(0);
        button(l, from.isEmpty() ? "Van…" : "Van: " + from, () -> pick("Van", s -> { from = s; home(); }));
        button(l, "⇅ Omwisselen", () -> { swap(); home(); });
        button(l, to.isEmpty() ? "Naar…" : "Naar: " + to, () -> pick("Naar", s -> { to = s; home(); }));
        button(l, (arriveBy ? "Aankomst: " : "Vertrek: ") + (when == null ? "nu" : format("EEE d/M HH:mm", when.getTime())), this::timeScreen);
        button(l, "🔍 Zoek", this::search);
        text(l, "★ Favorieten\nSleep de ene op de andere", 12);
        for (String fav : favorites()) {
            Button b = button(l, fav, () -> { from = fav; home(); });
            b.setOnLongClickListener(v -> v.startDragAndDrop(ClipData.newPlainText("s", fav), new View.DragShadowBuilder(v), fav, 0));
            b.setOnDragListener((v, e) -> {
                if (e.getAction() == DragEvent.ACTION_DRAG_ENTERED) v.setAlpha(0.4f);
                if (e.getAction() == DragEvent.ACTION_DRAG_EXITED || e.getAction() == DragEvent.ACTION_DRAG_ENDED) v.setAlpha(1f);
                if (e.getAction() == DragEvent.ACTION_DROP && !fav.equals(e.getLocalState())) {
                    from = (String) e.getLocalState();
                    to = fav;
                    when = null;
                    arriveBy = false;
                    handler.post(this::search);
                }
                return true;
            });
        }
        button(l, "+ Favoriet", () -> pick("Nieuwe favoriet", s -> { toggleFavorite(s); home(); }));
    }

    interface Choice { void chosen(String station); }
    interface Reply { void got(String json) throws JSONException; }

    void pick(String title, Choice choice) {
        screen = 1;
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int side = getResources().getDisplayMetrics().widthPixels / 12;
        l.setPadding(side, side, side, side);
        EditText input = new EditText(this);
        input.setHint(title + ": typ station");
        input.setSingleLine();
        ListView list = new ListView(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        list.setAdapter(adapter);
        l.addView(input);
        l.addView(list);
        setContentView(l);
        List<String> all = new ArrayList<>(stations.isEmpty() ? Arrays.asList(POPULAR) : stations);
        List<String> fav = favorites(), popular = Arrays.asList(POPULAR);
        Collections.sort(all, (a, c) -> {
            int d = score(c, fav, popular) - score(a, fav, popular);
            return d != 0 ? d : a.compareTo(c);
        });
        Runnable filter = () -> {
            String q = input.getText().toString().toLowerCase();
            adapter.clear();
            for (String s : all) if (s.toLowerCase().contains(q)) adapter.add(s);
        };
        filter.run();
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { filter.run(); }
            public void afterTextChanged(Editable e) {}
        });
        list.setOnItemClickListener((p, v, i, id) -> {
            String s = adapter.getItem(i);
            prefs.edit().putInt("u_" + s, prefs.getInt("u_" + s, 0) + 1).apply();
            choice.chosen(s);
        });
        list.setOnItemLongClickListener((p, v, i, id) -> {
            toggleFavorite(adapter.getItem(i));
            Toast.makeText(this, favorites().contains(adapter.getItem(i)) ? "★ Toegevoegd" : "Verwijderd", Toast.LENGTH_SHORT).show();
            return true;
        });
    }
    int score(String s, List<String> fav, List<String> popular) {
        return (fav.contains(s) ? 100000 : 0) + prefs.getInt("u_" + s, 0) * 10 + (popular.contains(s) ? 1 : 0);
    }

    void timeScreen() {
        if (when == null) when = Calendar.getInstance();
        LinearLayout l = page(1);
        text(l, format("EEE d MMM\nHH:mm", when.getTime()), 22);
        int[][] steps = {{Calendar.HOUR_OF_DAY, 1}, {Calendar.MINUTE, 5}, {Calendar.DATE, 1}};
        String[] names = {"uur", "5 min", "dag"};
        for (int i = 0; i < 3; i++) {
            int[] s = steps[i];
            LinearLayout row = new LinearLayout(this);
            l.addView(row);
            for (int sign : new int[]{-1, 1}) {
                Button b = button(row, (sign < 0 ? "− " : "+ ") + names[i], () -> { when.add(s[0], sign * s[1]); timeScreen(); });
                b.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            }
        }
        button(l, arriveBy ? "Aankomsttijd" : "Vertrektijd", () -> { arriveBy = !arriveBy; timeScreen(); });
        button(l, "Nu", () -> { when = null; arriveBy = false; home(); });
        button(l, "OK", this::home);
    }

    // ---------- resultaten ----------
    void swap() { String t = from; from = to; to = t; }

    void search() {
        if (from.isEmpty() || to.isEmpty() || from.equals(to)) {
            Toast.makeText(this, "Kies twee verschillende stations", Toast.LENGTH_SHORT).show();
            home();
            return;
        }
        prefs.edit().putString("from", from).putString("to", to).apply();
        LinearLayout l = page(2);
        text(l, from + "\n→ " + to, 15);
        button(l, "⇅ Omwisselen", () -> { swap(); search(); });
        button(l, "↻ Vernieuwen", this::load);
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        l.addView(results);
        text(results, "Laden…", 14);
        handler.post(refresh);
    }

    void load() {
        String q = "connections/?from=" + encode(from) + "&to=" + encode(to)
            + "&timesel=" + (arriveBy ? "arrival" : "departure");
        if (when != null) q += "&date=" + format("ddMMyy", when.getTime()) + "&time=" + format("HHmm", when.getTime());
        fetch(q, json -> {
            JSONArray list = new JSONObject(json).getJSONArray("connection");
            results.removeAllViews();
            text(results, "Bijgewerkt " + format("HH:mm:ss", new Date()), 11);
            for (int i = 0; i < list.length(); i++) show(list.getJSONObject(i));
        });
    }

    void show(JSONObject c) throws JSONException {
        JSONObject d = c.getJSONObject("departure"), a = c.getJSONObject("arrival");
        JSONObject vias = c.optJSONObject("vias");
        JSONArray v = vias == null ? new JSONArray() : vias.getJSONArray("via");
        String s = time(d) + " → " + time(a) + "\nSpoor " + d.optString("platform", "?")
            + " · " + c.optInt("duration") / 60 + " min · " + v.length() + "× over";
        for (int i = 0; i < v.length(); i++) {
            JSONObject x = v.getJSONObject(i), in = x.getJSONObject("arrival"), out = x.getJSONObject("departure");
            s += "\n↳ " + x.getString("station") + "\n   " + time(in) + " sp." + in.optString("platform", "?")
                + " → " + time(out) + " sp." + out.optString("platform", "?");
        }
        TextView t = text(results, s, 14);
        if (d.optInt("canceled") == 1 || a.optInt("canceled") == 1) t.setText("AFGESCHAFT\n" + s);
        t.setTextColor(d.optInt("delay") > 0 || a.optInt("delay") > 0 || d.optInt("canceled") == 1 ? 0xFFFFB74D : 0xFFFFFFFF);
        t.setPadding(0, 16, 0, 16);
    }

    String time(JSONObject o) throws JSONException {
        int delay = o.optInt("delay") / 60;
        return format("HH:mm", new Date(o.getLong("time") * 1000)) + (delay > 0 ? " +" + delay : "");
    }

    // ---------- opslag en netwerk ----------
    List<String> favorites() {
        List<String> l = new ArrayList<>(Arrays.asList(prefs.getString("fav", "").split("\n")));
        l.remove("");
        return l;
    }
    void toggleFavorite(String s) {
        List<String> l = favorites();
        if (!l.remove(s)) l.add(s);
        prefs.edit().putString("fav", TextUtils.join("\n", l)).apply();
    }
    void parseStations(String json) {
        try {
            JSONArray a = new JSONObject(json).getJSONArray("station");
            stations.clear();
            for (int i = 0; i < a.length(); i++) stations.add(a.getJSONObject(i).getString("name"));
        } catch (JSONException ignored) {}
    }
    static String format(String pattern, Date d) { return new SimpleDateFormat(pattern, new Locale("nl", "BE")).format(d); }
    static String encode(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { return s; }
    }
    void fetch(String path, Reply reply) {
        boolean isStations = path.startsWith("stations");
        int id = request;
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(API + path + "&format=json&lang=nl").openConnection();
                c.setRequestProperty("User-Agent", "TreinWear/1.0");
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                    for (String line; (line = r.readLine()) != null; ) sb.append(line);
                }
                runOnUiThread(() -> {
                    if (!isStations && id != request) return;
                    try { reply.got(sb.toString()); } catch (JSONException e) { error(); }
                });
            } catch (IOException e) {
                runOnUiThread(() -> { if (!isStations && id == request) error(); });
            }
        }).start();
    }
    void error() { Toast.makeText(this, "Ophalen mislukt, controleer internet", Toast.LENGTH_LONG).show(); }
}
