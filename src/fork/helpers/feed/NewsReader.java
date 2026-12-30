package desu.inugram.helpers.feed;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputFilter;
import android.widget.*;
import org.telegram.messenger.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

public final class NewsReader {
    private static SharedPreferences prefs(int account) {
        return MessagesController.getMainSettings(account);
    }

    private static String key(int account) {
        return "inu_news_" + UserConfig.getInstance(account).getClientUserId() + "_";
    }

    public static boolean manual(int a) {
        return prefs(a).getBoolean(key(a) + "manual", false);
    }

    public static boolean chronological(int a) {
        return prefs(a).getBoolean(key(a) + "latest", false);
    }

    private static Set<String> tokens(String value) {
        Set<String> result = new HashSet<>();
        for (String part : value.toLowerCase(Locale.ROOT).split("[,،\\n]")) {
            if (!part.trim().isEmpty()) result.add(part.trim());
        }
        return result;
    }

    private static String body(MessageObject m) {
        return m.messageOwner.message == null ? "" : m.messageOwner.message.trim();
    }

    private static String channel(MessageObject m) {
        return Long.toString(-m.getDialogId());
    }

    private static String code(String lang) {
        return lang == null ? "" : lang.toLowerCase(Locale.ROOT).split("[-_]", 2)[0];
    }

    private final Set<String> words, channels, languages;
    private final Pattern pattern;
    private final Map<String, String> seen;
    private final boolean latest;
    private final Runnable redraw;
    private static final Map<MessageObject, String> detected = new WeakHashMap<>();

    public NewsReader(int a, int page, Runnable redraw) {
        SharedPreferences p = prefs(a);
        String k = key(a);
        this.redraw = redraw;
        latest = page == 1 && chronological(a);
        seen = p.getBoolean(k + "unique", false) ? new HashMap<>() : null;
        words = tokens(p.getString(k + "words", ""));
        channels = tokens(p.getString(k + "channels", ""));
        languages = tokens(p.getString(k + "languages", ""));
        String expression = p.getString(k + "regex", "");
        pattern = expression.isEmpty() ? null : compile(expression);
    }

    public ArrayList<Object> order(ArrayList<Object> items) {
        if (!latest) return items;
        ArrayList<Object> result = new ArrayList<>(items);
        Collections.sort(result, (x, y) -> Integer.compare(date(y), date(x)));
        return result;
    }

    private static int date(Object x) {
        return x instanceof MessageObject ? ((MessageObject) x).messageOwner.date : Integer.MIN_VALUE;
    }

    public boolean accept(MessageObject m) {
        if (!channels.isEmpty() && !channels.contains(channel(m))) return false;
        if (words.isEmpty() && pattern == null && languages.isEmpty() && seen == null) return true;
        String text = body(m);
        String folded = text.toLowerCase(Locale.ROOT);
        for (String word : words) if (folded.contains(word)) return false;
        if (pattern != null && pattern.matcher(text).find()) return false;
        if (!languages.isEmpty()) {
            String lang = code(m.messageOwner.originalLanguage);
            if (lang.isEmpty() || lang.equals("und")) {
                if (!detected.containsKey(m) && !text.isEmpty() && LanguageDetector.hasSupport()) {
                    detected.put(m, "");
                    LanguageDetector.detectLanguage(text, result -> AndroidUtilities.runOnUIThread(() -> {
                        detected.put(m, code(result));
                        if (languages.contains(code(result))) redraw.run();
                    }), ignored -> {});
                }
                lang = detected.get(m);
            }
            if (!languages.contains(lang)) return false;
        }
        if (seen == null || folded.isEmpty()) return true;
        String id = folded.replaceAll("\\s+", " ");
        if (!seen.containsKey(id)) seen.put(id, channel(m));
        return seen.get(id).equals(channel(m));
    }

    private static Pattern compile(String s) {
        // entiny: avoid repeated backtracking on untrusted post text.
        if (s.length() > 120 || s.matches("(?s).*[(){}*+?].*") || s.matches("(?s).*\\\\[1-9].*"))
            throw new PatternSyntaxException("Unsupported repetition", s, -1);
        return Pattern.compile(s, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static CheckBox check(LinearLayout box, int label, boolean value) {
        CheckBox view = new CheckBox(box.getContext());
        view.setText(label);
        view.setChecked(value);
        box.addView(view);
        return view;
    }

    private static EditText field(LinearLayout box, int label, String value, int limit) {
        TextView title = new TextView(box.getContext());
        title.setText(label);
        box.addView(title);
        EditText view = new EditText(box.getContext());
        view.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        view.setText(value);
        box.addView(view);
        return view;
    }

    public static void settings(Context c, int a, Runnable changed) {
        SharedPreferences p = prefs(a);
        String k = key(a);
        ScrollView scroll = new ScrollView(c);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = AndroidUtilities.dp(16);
        box.setPadding(pad, pad, pad, pad);
        scroll.addView(box);
        CheckBox latest = check(box, R.string.InuNewsLatest, chronological(a));
        CheckBox unique = check(box, R.string.InuNewsUnique, p.getBoolean(k + "unique", false));
        CheckBox manual = check(box, R.string.InuNewsManual, manual(a));
        EditText words = field(box, R.string.InuNewsWords, p.getString(k + "words", ""), 1024);
        EditText regex = field(box, R.string.InuNewsRegex, p.getString(k + "regex", ""), 120);
        EditText languages = field(box, R.string.InuNewsLangs, p.getString(k + "languages", ""), 200);
        EditText channels = field(box, R.string.InuNewsChannels, p.getString(k + "channels", ""), 4096);
        AlertDialog dialog = new AlertDialog.Builder(c).setTitle(R.string.InuNewsReader).setView(scroll)
            .setPositiveButton(android.R.string.ok, null).setNegativeButton(android.R.string.cancel, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String expression = regex.getText().toString().trim();
            try { compile(expression); } catch (PatternSyntaxException e) {
                regex.setError(c.getString(R.string.InuNewsRegex));
                return;
            }
            for (String id : tokens(channels.getText().toString())) if (!id.matches("[1-9][0-9]{0,18}")) {
                channels.setError(c.getString(R.string.InuNewsChannels));
                return;
            }
            p.edit().putBoolean(k + "latest", latest.isChecked()).putBoolean(k + "unique", unique.isChecked())
                .putBoolean(k + "manual", manual.isChecked()).putString(k + "words", words.getText().toString())
                .putString(k + "regex", expression).putString(k + "languages", languages.getText().toString())
                .putString(k + "channels", channels.getText().toString()).apply();
            dialog.dismiss();
            changed.run();
        });
    }

    public static boolean canSave(int a, MessageObject m) {
        return !body(m).isEmpty() && !m.messageOwner.noforwards
            && !MessagesController.getInstance(a).isPeerNoForwards(m.getDialogId());
    }

    private static JSONArray saved(int a) {
        try {
            return new JSONArray(prefs(a).getString(key(a) + "saved", "[]"));
        } catch (org.json.JSONException e) {
            return new JSONArray();
        }
    }

    private static void write(int a, JSONArray posts) {
        prefs(a).edit().putString(key(a) + "saved", posts.toString()).apply();
    }

    public static void save(Context c, int a, MessageObject m) {
        if (c == null || !canSave(a, m)) return;
        JSONArray posts = saved(a);
        String id = channel(m) + "/" + m.getId();
        try {
            for (int i = posts.length() - 1; i >= 0; i--)
                if (posts.getJSONObject(i).getString("id").equals(id)) posts.remove(i);
            if (posts.length() >= 100) {
                Toast.makeText(c, R.string.InuNewsFull, Toast.LENGTH_LONG).show();
                return;
            }
            org.telegram.tlgen.TLGen_Chat chat = MessagesController.getInstance(a).getChat(-m.getDialogId());
            String title = (chat == null ? channel(m) : chat.title) + " · " + new Date(1000L * m.messageOwner.date);
            posts.put(new JSONObject().put("id", id).put("title", title).put("body", body(m)));
            write(a, posts);
            Toast.makeText(c, R.string.InuNewsSaved, Toast.LENGTH_SHORT).show();
        } catch (org.json.JSONException e) {
            FileLog.e(e);
        }
    }

    public static void library(Context c, int a) {
        JSONArray posts = saved(a);
        String[] titles = new String[posts.length()];
        for (int i = 0; i < titles.length; i++) {
            JSONObject post = posts.optJSONObject(titles.length - i - 1);
            String text = post.optString("body");
            titles[i] = post.optString("title") + "\n" + text.substring(0, Math.min(64, text.length()));
        }
        AlertDialog.Builder list = new AlertDialog.Builder(c).setTitle(R.string.InuNewsSaved);
        if (titles.length == 0) list.setMessage(R.string.InuNewsEmpty);
        else list.setItems(titles, (d, i) -> {
            int index = titles.length - i - 1;
            JSONObject post = posts.optJSONObject(index);
            new AlertDialog.Builder(c).setTitle(post.optString("title")).setMessage(post.optString("body"))
                .setPositiveButton(android.R.string.ok, null).setNegativeButton(R.string.Delete, (dialog, button) -> {
                    posts.remove(index);
                    write(a, posts);
                    library(c, a);
                }).show();
        });
        list.setPositiveButton(android.R.string.cancel, null).show();
    }

    public static void select(Context c, int a, MessageObject m, Runnable changed) {
        String k = key(a) + "channels";
        Set<String> selected = tokens(prefs(a).getString(k, ""));
        String id = channel(m);
        if (!selected.remove(id)) selected.add(id);
        prefs(a).edit().putString(k, android.text.TextUtils.join(", ", selected)).apply();
        Toast.makeText(c, c.getString(R.string.InuNewsSelect) + " · " + id, Toast.LENGTH_SHORT).show();
        changed.run();
    }
}
