package com.example.npjava;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;

/**
 * Database Manager: create / rename / delete SQLite databases, create and alter tables, browse and edit rows,
 * manage indexes and run SQL. Screens: database list -> database (Tables | SQL) -> table (Data | Structure).
 */
public class DatabaseActivity extends AppCompatActivity {

    public static final String EXTRA_DB_PATH = "db_path";

    private static final int PAGE_SIZE = 50;
    private static final int MAX_RESULT_ROWS = 500;
    private static final String PREFS = "np_db_prefs";
    private static final String KEY_HISTORY = "sql_history";
    private static final String[] TYPES = {"INTEGER", "TEXT", "REAL", "NUMERIC", "BLOB", "VARCHAR(255)", "DATE", "DATETIME", "BOOLEAN"};

    private enum Screen { LIST, DB, TABLE }

    private interface Work<T> { T call() throws Exception; }
    private interface Done<T> { void run(T value); }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean alive = true;

    // chrome
    private LinearLayout header, actionBox, tabBar;
    private TextView titleView, subtitleView;
    private FrameLayout content;

    // navigation state
    private Screen screen = Screen.LIST;
    private DbEngine engine;
    private File curDb;
    private String curTable;
    private DbEngine.Meta curMeta;
    private int dbTab = 0;
    private int tableTab = 0;
    private String sqlDraft = "";
    private List<DbEngine.ObjInfo> knownObjects = new ArrayList<>();

    // table data state
    private String where = "";
    private String orderCol;
    private boolean orderAsc = true;
    private int pageIdx = 0;
    private long totalRows = 0;
    private DbEngine.Page curPage;
    private int loadSeq = 0;
    private FrameLayout dataHolder;
    private TextView pagerLabel, prevBtn, nextBtn;

    // sql tab state
    private boolean sqlRunning = false;

    // ====================================================================== lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        DbPaths.init(this);

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (bars != null) {
            bars.setAppearanceLightStatusBars(!night);
            bars.setAppearanceLightNavigationBars(!night);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(DbUi.col(this, R.color.np_bg));

        header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(DbUi.col(this, R.color.np_bar));
        header.addView(DbUi.iconButton(this, R.drawable.ic_arrow_left, R.color.np_icon, "Back", v -> goBack()),
                DbUi.lpMargin(this, DbUi.dp(this, 44), DbUi.dp(this, 44), 4, 6, 0, 6));

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleView = DbUi.label(this, "", 18, R.color.np_text_strong, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        subtitleView = DbUi.label(this, "", 12, R.color.np_muted, false);
        subtitleView.setSingleLine(true);
        subtitleView.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        titleBox.addView(titleView);
        titleBox.addView(subtitleView);
        header.addView(titleBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        actionBox = new LinearLayout(this);
        actionBox.setOrientation(LinearLayout.HORIZONTAL);
        actionBox.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(actionBox, DbUi.lpMargin(this, -2, -2, 0, 0, 4, 0));
        root.addView(header, DbUi.lp(-1, -2));

        View divider = new View(this);
        divider.setBackgroundColor(DbUi.col(this, R.color.np_border));
        root.addView(divider, DbUi.lp(-1, 1));

        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(DbUi.col(this, R.color.np_bar));
        tabBar.setVisibility(View.GONE);
        root.addView(tabBar, DbUi.lp(-1, -2));

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            header.setPadding(0, sys.top, 0, 0);
            v.setPadding(sys.left, 0, sys.right, Math.max(sys.bottom, ime.bottom));
            return insets;
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                goBack();
            }
        });

        String path = getIntent() != null ? getIntent().getStringExtra(EXTRA_DB_PATH) : null;
        if (path != null) {
            showList();
            openDb(new File(path));
        } else {
            showList();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String path = intent.getStringExtra(EXTRA_DB_PATH);
        if (path != null) openDb(new File(path));
    }

    @Override
    protected void onDestroy() {
        alive = false;
        DbEngine e = engine;
        engine = null;
        worker.execute(() -> {
            if (e != null) e.close();
        });
        worker.shutdown();
        super.onDestroy();
    }

    // ====================================================================== helpers

    private int dp(float v) {
        return DbUi.dp(this, v);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private static String msgOf(Throwable t) {
        String m = t.getMessage();
        return (m == null || m.isEmpty()) ? t.getClass().getSimpleName() : m;
    }

    private <T> void async(Work<T> work, Done<T> ok, Done<String> fail) {
        worker.execute(() -> {
            try {
                T result = work.call();
                ui.post(() -> {
                    if (alive) ok.run(result);
                });
            } catch (Throwable t) {
                ui.post(() -> {
                    if (alive) fail.run(msgOf(t));
                });
            }
        });
    }

    private void setContent(View v) {
        content.removeAllViews();
        content.addView(v, new FrameLayout.LayoutParams(-1, -1));
    }

    private void setHeader(String title, String subtitle, View... actions) {
        titleView.setText(title);
        subtitleView.setText(subtitle);
        subtitleView.setVisibility(subtitle == null || subtitle.isEmpty() ? View.GONE : View.VISIBLE);
        actionBox.removeAllViews();
        for (View a : actions) actionBox.addView(a);
    }

    private void renderTabs(String[] labels, int selected, IntConsumer onSelect) {
        tabBar.removeAllViews();
        tabBar.setVisibility(View.VISIBLE);
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            boolean on = i == selected;
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView t = DbUi.label(this, labels[i], 14, on ? R.color.np_accent : R.color.np_muted, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(12), 0, dp(10));
            tab.addView(t, DbUi.lp(-1, -2));
            View bar = new View(this);
            bar.setBackgroundColor(on ? DbUi.col(this, R.color.np_accent) : Color.TRANSPARENT);
            tab.addView(bar, DbUi.lp(-1, dp(2)));
            tab.setOnClickListener(v -> {
                if (idx != selected) onSelect.accept(idx);
            });
            tabBar.addView(tab, new LinearLayout.LayoutParams(0, -2, 1f));
        }
    }

    private void hideTabs() {
        tabBar.removeAllViews();
        tabBar.setVisibility(View.GONE);
    }

    private ScrollView listScroll(LinearLayout list) {
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(14), dp(12), dp(14), dp(96));
        ScrollView sv = new ScrollView(this);
        sv.setClipToPadding(false);
        sv.addView(list, new FrameLayout.LayoutParams(-1, -2));
        return sv;
    }

    private View iconAction(int drawable, String desc, View.OnClickListener l) {
        return DbUi.iconButton(this, drawable, R.color.np_icon, desc, l);
    }

    private void copyToClipboard(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
    }

    private void showError(LinearLayout into, String msg) {
        into.removeAllViews();
        TextView t = DbUi.label(this, msg, 14, R.color.np_danger, false);
        t.setTextIsSelectable(true);
        into.addView(t, DbUi.lp(-1, -2));
    }

    private LinearLayout emptyState(int icon, String title, String hint) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setPadding(dp(24), dp(48), dp(24), dp(24));
        l.addView(DbUi.iconView(this, icon, R.color.np_muted, 48));
        TextView t = DbUi.label(this, title, 16, R.color.np_text_strong, true);
        t.setGravity(Gravity.CENTER);
        l.addView(t, DbUi.lpMargin(this, -2, -2, 0, 12, 0, 4));
        TextView h = DbUi.label(this, hint, 13, R.color.np_muted, false);
        h.setGravity(Gravity.CENTER);
        l.addView(h, DbUi.lp(-2, -2));
        return l;
    }

    /** Horizontal clickable card used for list rows. */
    private LinearLayout rowCard() {
        LinearLayout c = DbUi.card(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setBackground(DbUi.ripple(this, DbUi.rect(this, DbUi.col(this, R.color.np_surface), DbUi.col(this, R.color.np_border), 16)));
        c.setClickable(true);
        c.setFocusable(true);
        return c;
    }

    private void goBack() {
        switch (screen) {
            case TABLE:
                showDb();
                break;
            case DB:
                closeEngine();
                showList();
                break;
            default:
                finish();
        }
    }

    private void closeEngine() {
        final DbEngine old = engine;
        engine = null;
        if (old != null) worker.execute(old::close);
    }

    // ====================================================================== screen 1: database list

    private void showList() {
        screen = Screen.LIST;
        curDb = null;
        hideTabs();
        setHeader("Databases", DbPaths.displayPath(), iconAction(R.drawable.ic_info, "JDBC help", v -> showJdbcHelp()));

        FrameLayout frame = new FrameLayout(this);
        LinearLayout list = new LinearLayout(this);
        frame.addView(listScroll(list), new FrameLayout.LayoutParams(-1, -1));

        if (!DbPaths.isSharedStorage()) {
            LinearLayout warn = DbUi.card(this);
            warn.addView(DbUi.label(this, "Storage permission is not granted, so databases are kept inside the app. "
                    + "Grant file access from the main screen to store them in Storage/NPjava/Databases.", 12, R.color.np_muted, false));
            list.addView(warn, DbUi.lpMargin(this, -1, -2, 0, 0, 0, 10));
        }

        File[] files = DbPaths.dir().listFiles(f -> f.isFile() && DbPaths.isDatabaseFileName(f.getName()));
        if (files == null) files = new File[0];
        Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        if (files.length == 0) {
            list.addView(emptyState(R.drawable.ic_database, "No databases yet", "Tap + to create your first database."));
        }
        DateFormat df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
        for (File f : files) {
            LinearLayout card = rowCard();
            card.addView(DbUi.iconView(this, R.drawable.ic_database, R.color.np_accent, 28), DbUi.lpMargin(this, dp(28), dp(28), 0, 0, 12, 0));
            LinearLayout text = new LinearLayout(this);
            text.setOrientation(LinearLayout.VERTICAL);
            TextView name = DbUi.label(this, f.getName(), 16, R.color.np_text_strong, true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            text.addView(name);
            text.addView(DbUi.label(this, DbUi.humanSize(f.length()) + " · " + df.format(new Date(f.lastModified())), 12, R.color.np_muted, false));
            card.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));
            addMore(card, anchor -> showDbMenu(anchor, f));
            card.setOnClickListener(v -> openDb(f));
            list.addView(card, DbUi.lpMargin(this, -1, -2, 0, 0, 0, 10));
        }
        frame.addView(DbUi.fab(this, v -> showCreateDbDialog()));
        setContent(frame);
    }

    private void addMore(LinearLayout card, View.OnClickListener l) {
        card.addView(DbUi.iconButton(this, R.drawable.ic_more, R.color.np_icon, "More", l));
    }

    private void showDbMenu(View anchor, File f) {
        new DbUi.Pop(this)
                .add("Open", R.drawable.ic_database, false, () -> openDb(f))
                .add("Rename", R.drawable.ic_edit, false, () -> showRenameDbDialog(f))
                .add("Share", R.drawable.ic_share, false, () -> shareDb(f))
                .add("Delete", R.drawable.ic_delete, true, () -> confirmDeleteDb(f))
                .show(anchor);
    }

    private String validDbName(String raw) {
        String n = raw.trim();
        if (n.isEmpty() || n.length() > 60 || n.startsWith(".") || !n.matches("[A-Za-z0-9 _.\\-]+")) return null;
        if (!DbPaths.isDatabaseFileName(n)) n = n + ".db";
        return n;
    }

    private void showCreateDbDialog() {
        EditText name = DbUi.input(this, "Database name, e.g. school", "");
        new DbUi.Dlg(this, "New database")
                .message("It will be created in " + DbPaths.displayPath())
                .add(name, DbUi.lpMargin(this, -1, -2, 0, 12, 0, 0))
                .focus(name)
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Create", DbUi.BTN_ACCENT, d -> {
                    String n = validDbName(name.getText().toString());
                    if (n == null) {
                        d.error("Use letters, digits, space, _ - . (max 60 characters)");
                        return;
                    }
                    File f = new File(DbPaths.dir(), n);
                    if (f.exists()) {
                        d.error("\"" + n + "\" already exists");
                        return;
                    }
                    d.dismiss();
                    openDb(f); // opening creates the file
                })
                .show();
    }

    private void showRenameDbDialog(File f) {
        EditText name = DbUi.input(this, "New name", f.getName());
        name.setSelection(0, f.getName().lastIndexOf('.') > 0 ? f.getName().lastIndexOf('.') : f.getName().length());
        new DbUi.Dlg(this, "Rename database")
                .add(name, DbUi.lpMargin(this, -1, -2, 0, 4, 0, 0))
                .focus(name)
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Rename", DbUi.BTN_ACCENT, d -> {
                    String n = validDbName(name.getText().toString());
                    if (n == null) {
                        d.error("Use letters, digits, space, _ - . (max 60 characters)");
                        return;
                    }
                    File target = new File(f.getParentFile(), n);
                    if (target.exists() && !target.equals(f)) {
                        d.error("\"" + n + "\" already exists");
                        return;
                    }
                    if (!f.renameTo(target)) {
                        d.error("Could not rename the file");
                        return;
                    }
                    d.dismiss();
                    showList();
                })
                .show();
    }

    private void confirmDeleteDb(File f) {
        new DbUi.Dlg(this, "Delete database?")
                .message("\"" + f.getName() + "\" and all of its tables will be deleted permanently.")
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Delete", DbUi.BTN_DANGER, d -> {
                    d.busy(true);
                    async(() -> SQLiteDatabase.deleteDatabase(f), ok -> {
                        d.dismiss();
                        toast(ok ? "Database deleted" : "Could not delete the file");
                        if (screen == Screen.LIST) showList();
                    }, msg -> {
                        d.busy(false);
                        d.error(msg);
                    });
                })
                .show();
    }

    private void shareDb(File f) {
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".provider", f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("application/octet-stream");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Share database"));
        } catch (Exception e) {
            toast("Cannot share: " + msgOf(e));
        }
    }

    private void openDb(File f) {
        closeEngine();
        async(() -> new DbEngine(f), e -> {
            engine = e;
            curDb = f;
            dbTab = 0;
            showDb();
        }, msg -> toast("Cannot open database: " + msg));
    }

    // ====================================================================== JDBC help

    private static final String JDBC_SAMPLE =
            "import java.sql.*;\n\n"
                    + "public class Main {\n"
                    + "    public static void main(String[] args) throws Exception {\n"
                    + "        try (Connection con = DriverManager.getConnection(\"jdbc:sqlite:school.db\");\n"
                    + "             Statement st = con.createStatement()) {\n"
                    + "            st.executeUpdate(\"CREATE TABLE IF NOT EXISTS student (id INTEGER PRIMARY KEY, name TEXT)\");\n"
                    + "            st.executeUpdate(\"INSERT INTO student (name) VALUES ('Asha')\");\n"
                    + "            try (ResultSet rs = st.executeQuery(\"SELECT * FROM student\")) {\n"
                    + "                while (rs.next()) {\n"
                    + "                    System.out.println(rs.getInt(\"id\") + \" \" + rs.getString(\"name\"));\n"
                    + "                }\n"
                    + "            }\n"
                    + "        }\n"
                    + "    }\n"
                    + "}\n";

    private void showJdbcHelp() {
        TextView code = DbUi.mono(this, JDBC_SAMPLE, 11, R.color.np_text);
        code.setTextIsSelectable(true);
        code.setPadding(dp(12), dp(10), dp(12), dp(10));
        code.setBackground(DbUi.rect(this, DbUi.col(this, R.color.np_bg), DbUi.col(this, R.color.np_border), 12));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.addView(code);
        new DbUi.Dlg(this, "Use SQLite from Java (JDBC)")
                .message("The SQLite JDBC driver is built in: no jar is needed. Programs you run in NP Java and this "
                        + "manager share the same databases.\n\n"
                        + "jdbc:sqlite:school.db  →  " + DbPaths.displayPath() + "school.db\n"
                        + "jdbc:sqlite::memory:  →  temporary database\n"
                        + "jdbc:sqlite:school.db?foreign_keys=true  →  enforce foreign keys")
                .add(hs, DbUi.lpMargin(this, -1, -2, 0, 12, 0, 0))
                .button("Close", DbUi.BTN_MUTED, null)
                .button("Copy example", DbUi.BTN_ACCENT, d -> {
                    copyToClipboard("JDBC example", JDBC_SAMPLE);
                    toast("Example copied");
                })
                .show();
    }

    private void copyJdbcUrl() {
        if (curDb == null) return;
        boolean inDir = curDb.getParentFile() != null && curDb.getParentFile().equals(DbPaths.dir());
        String url = "jdbc:sqlite:" + (inDir ? curDb.getName() : curDb.getAbsolutePath());
        copyToClipboard("JDBC URL", url);
        toast("Copied " + url);
    }

    // ====================================================================== screen 2: one database

    private void showDb() {
        screen = Screen.DB;
        curTable = null;
        curMeta = null;
        setHeader(curDb.getName(), sizeSubtitle(), iconAction(R.drawable.ic_copy, "Copy JDBC URL", v -> copyJdbcUrl()));
        final DbEngine eng = engine;
        async(eng::sqliteVersion, v -> {
            if (engine == eng && screen == Screen.DB) subtitleView.setText(sizeSubtitle() + " · SQLite " + v);
        }, msg -> { });
        renderDbScreen();
    }

    private String sizeSubtitle() {
        return curDb == null ? "" : DbUi.humanSize(curDb.length());
    }

    private void renderDbScreen() {
        renderTabs(new String[]{"Tables", "SQL"}, dbTab, i -> {
            dbTab = i;
            renderDbScreen();
        });
        setContent(dbTab == 0 ? buildTablesTab() : buildSqlTab());
    }

    // ---------------------------------------------------------------------- tables tab

    private View buildTablesTab() {
        FrameLayout frame = new FrameLayout(this);
        LinearLayout list = new LinearLayout(this);
        frame.addView(listScroll(list), new FrameLayout.LayoutParams(-1, -1));
        frame.addView(DbUi.fab(this, v -> showCreateTableDialog()));
        list.addView(DbUi.label(this, "Loading…", 14, R.color.np_muted, false));

        final DbEngine eng = engine;
        async(eng::listObjects, objs -> {
            if (engine != eng || screen != Screen.DB || dbTab != 0) return;
            knownObjects = objs;
            fillTables(list, objs);
        }, msg -> {
            if (engine == eng) showError(list, msg);
        });
        return frame;
    }

    private void fillTables(LinearLayout list, List<DbEngine.ObjInfo> objs) {
        list.removeAllViews();
        if (objs.isEmpty()) {
            list.addView(emptyState(R.drawable.ic_table, "No tables yet",
                    "Tap + to create a table, or open the SQL tab and run CREATE TABLE."));
            return;
        }
        for (DbEngine.ObjInfo o : objs) {
            LinearLayout card = rowCard();
            card.addView(DbUi.iconView(this, R.drawable.ic_table, o.isView() ? R.color.np_muted : R.color.np_accent, 26),
                    DbUi.lpMargin(this, dp(26), dp(26), 0, 0, 12, 0));
            LinearLayout text = new LinearLayout(this);
            text.setOrientation(LinearLayout.VERTICAL);
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = DbUi.label(this, o.name, 16, R.color.np_text_strong, true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            line.addView(name, DbUi.lp(-2, -2));
            if (o.isView()) line.addView(DbUi.chip(this, "VIEW", R.color.np_muted), DbUi.lpMargin(this, -2, -2, 8, 0, 0, 0));
            text.addView(line);
            String rows = o.rows < 0 ? "? rows" : o.rows + (o.rows == 1 ? " row" : " rows");
            text.addView(DbUi.label(this, rows + " · " + o.cols + (o.cols == 1 ? " column" : " columns"), 12, R.color.np_muted, false));
            card.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));
            addMore(card, anchor -> showObjectMenu(anchor, o));
            card.setOnClickListener(v -> showTable(o.name));
            list.addView(card, DbUi.lpMargin(this, -1, -2, 0, 0, 0, 10));
        }
    }

    private void showObjectMenu(View anchor, DbEngine.ObjInfo o) {
        DbUi.Pop pop = new DbUi.Pop(this).add("Open", R.drawable.ic_table, false, () -> showTable(o.name));
        if (!o.isView()) {
            pop.add("Rename", R.drawable.ic_edit, false, () -> showRenameTableDialog(o.name));
            pop.add("Empty table", R.drawable.ic_close, false, () -> confirmEmptyTable(o.name));
        }
        pop.add(o.isView() ? "Drop view" : "Drop table", R.drawable.ic_delete, true, () -> confirmDropObject(o.name, o.isView()));
        pop.show(anchor);
    }

    private void reloadTablesTab() {
        if (screen == Screen.DB && dbTab == 0) setContent(buildTablesTab());
    }

    private void showRenameTableDialog(String oldName) {
        EditText name = DbUi.input(this, "New table name", oldName);
        name.setSelectAllOnFocus(true);
        final DbEngine eng = engine;
        new DbUi.Dlg(this, "Rename table")
                .add(name, DbUi.lpMargin(this, -1, -2, 0, 4, 0, 0))
                .focus(name)
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Rename", DbUi.BTN_ACCENT, d -> {
                    String n = name.getText().toString().trim();
                    d.busy(true);
                    async(() -> {
                        eng.renameTable(oldName, n);
                        return n;
                    }, newName -> {
                        d.dismiss();
                        toast("Table renamed");
                        if (screen == Screen.TABLE) {
                            curTable = newName;
                            showTable(newName);
                        } else {
                            reloadTablesTab();
                        }
                    }, msg -> {
                        d.busy(false);
                        d.error(msg);
                    });
                })
                .show();
    }

    private void confirmEmptyTable(String table) {
        final DbEngine eng = engine;
        new DbUi.Dlg(this, "Empty table?")
                .message("All rows of \"" + table + "\" will be deleted. The table itself is kept.")
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Delete rows", DbUi.BTN_DANGER, d -> {
                    d.busy(true);
                    async(() -> {
                        eng.emptyTable(table);
                        return true;
                    }, ok -> {
                        d.dismiss();
                        toast("Table emptied");
                        if (screen == Screen.TABLE) {
                            pageIdx = 0;
                            renderTableScreen();
                        } else {
                            reloadTablesTab();
                        }
                    }, msg -> {
                        d.busy(false);
                        d.error(msg);
                    });
                })
                .show();
    }

    private void confirmDropObject(String name, boolean view) {
        final DbEngine eng = engine;
        String kind = view ? "view" : "table";
        new DbUi.Dlg(this, "Drop " + kind + "?")
                .message("\"" + name + "\" will be deleted permanently" + (view ? "." : " together with all of its data."))
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Drop", DbUi.BTN_DANGER, d -> {
                    d.busy(true);
                    async(() -> {
                        eng.dropObject(name, view);
                        return true;
                    }, ok -> {
                        d.dismiss();
                        toast(view ? "View dropped" : "Table dropped");
                        if (screen == Screen.TABLE) showDb();
                        else reloadTablesTab();
                    }, msg -> {
                        d.busy(false);
                        d.error(msg);
                    });
                })
                .show();
    }

    // ---------------------------------------------------------------------- toggle chip + type picker

    private static final class Toggle extends TextView {
        boolean on;

        Toggle(Context c) {
            super(c);
        }
    }

    private Toggle toggle(String label, boolean initial, Runnable onChange) {
        Toggle t = new Toggle(this);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), dp(6), dp(10), dp(6));
        t.setClickable(true);
        setToggle(t, initial);
        t.setOnClickListener(v -> {
            setToggle(t, !t.on);
            if (onChange != null) onChange.run();
        });
        return t;
    }

    private void setToggle(Toggle t, boolean on) {
        t.on = on;
        t.setTextColor(DbUi.col(this, on ? R.color.np_on_accent : R.color.np_text));
        t.setBackground(DbUi.rect(this, on ? DbUi.col(this, R.color.np_accent) : 0,
                on ? DbUi.col(this, R.color.np_accent) : DbUi.col(this, R.color.np_border), 14));
    }

    /** A button that shows the chosen SQL type and lets the user pick another. Value is kept in getTag(). */
    private TextView typeButton(String initial, Runnable onChange) {
        TextView t = DbUi.label(this, "", 14, R.color.np_text_strong, true);
        setTypeText(t, initial);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(10), dp(12), dp(10));
        t.setBackground(DbUi.ripple(this, DbUi.rect(this, DbUi.col(this, R.color.np_bg), DbUi.col(this, R.color.np_border), 12)));
        t.setClickable(true);
        t.setOnClickListener(v -> {
            DbUi.Pop pop = new DbUi.Pop(this);
            for (String type : TYPES) {
                pop.add(type, () -> {
                    setTypeText(t, type);
                    if (onChange != null) onChange.run();
                });
            }
            pop.add("Custom…", R.drawable.ic_edit, false, () -> {
                EditText custom = DbUi.input(this, "e.g. VARCHAR(50) or DECIMAL(10,2)", typeOf(t));
                new DbUi.Dlg(this, "Custom type")
                        .add(custom)
                        .focus(custom)
                        .button("Cancel", DbUi.BTN_MUTED, null)
                        .button("OK", DbUi.BTN_ACCENT, d -> {
                            setTypeText(t, custom.getText().toString().trim());
                            d.dismiss();
                            if (onChange != null) onChange.run();
                        })
                        .show();
            });
            pop.show(t, Gravity.START);
        });
        return t;
    }

    private void setTypeText(TextView t, String type) {
        t.setTag(type);
        t.setText((type.isEmpty() ? "(no type)" : type) + " ▾");
    }

    private static String typeOf(TextView typeButton) {
        return (String) typeButton.getTag();
    }

    // ---------------------------------------------------------------------- create table

    private final class ColRow {
        final LinearLayout view = new LinearLayout(DatabaseActivity.this);
        EditText name, dflt;
        TextView type;
        Toggle pk, ai, nn, uq;

        DbEngine.ColDef def() {
            DbEngine.ColDef d = new DbEngine.ColDef();
            d.name = name.getText().toString().trim();
            d.type = typeOf(type);
            d.pk = pk.on;
            d.autoInc = ai.on;
            d.notNull = nn.on;
            d.unique = uq.on;
            d.dflt = dflt.getText().toString().trim();
            return d;
        }
    }

    private ColRow newColRow(List<ColRow> rows, LinearLayout box, boolean isFirst) {
        ColRow r = new ColRow();
        r.view.setOrientation(LinearLayout.VERTICAL);
        r.view.setPadding(dp(10), dp(10), dp(10), dp(10));
        r.view.setBackground(DbUi.rect(this, DbUi.col(this, R.color.np_bg), DbUi.col(this, R.color.np_border), 14));

        LinearLayout line1 = new LinearLayout(this);
        line1.setGravity(Gravity.CENTER_VERTICAL);
        r.name = DbUi.input(this, "Column name", isFirst ? "id" : "");
        line1.addView(r.name, new LinearLayout.LayoutParams(0, -2, 1f));
        r.type = typeButton(isFirst ? "INTEGER" : "TEXT", () -> {
            if (!"INTEGER".equals(typeOf(r.type))) setToggle(r.ai, false);
        });
        line1.addView(r.type, DbUi.lpMargin(this, -2, -2, 8, 0, 0, 0));
        line1.addView(DbUi.iconButton(this, R.drawable.ic_close, R.color.np_muted, "Remove column", v -> {
            rows.remove(r);
            box.removeView(r.view);
        }), DbUi.lpMargin(this, dp(40), dp(40), 2, 0, 0, 0));
        r.view.addView(line1);

        LinearLayout line2 = new LinearLayout(this);
        line2.setGravity(Gravity.CENTER_VERTICAL);
        r.pk = toggle("PK", isFirst, () -> {
            if (!r.pk.on) setToggle(r.ai, false);
        });
        r.ai = toggle("AI", isFirst, () -> {
            if (r.ai.on) {
                setToggle(r.pk, true);
                r.type.setTag("INTEGER");
                r.type.setText("INTEGER ▾");
            }
        });
        r.nn = toggle("NOT NULL", false, null);
        r.uq = toggle("UNIQUE", false, null);
        for (Toggle t : new Toggle[]{r.pk, r.ai, r.nn, r.uq}) {
            line2.addView(t, DbUi.lpMargin(this, -2, -2, 0, 0, 6, 0));
        }
        r.view.addView(line2, DbUi.lpMargin(this, -1, -2, 0, 8, 0, 0));

        r.dflt = DbUi.input(this, "Default value (optional)", "");
        r.view.addView(r.dflt, DbUi.lpMargin(this, -1, -2, 0, 8, 0, 0));
        return r;
    }

    private void showCreateTableDialog() {
        final DbEngine eng = engine;
        EditText tableName = DbUi.input(this, "Table name, e.g. student", "");
        LinearLayout colsBox = new LinearLayout(this);
        colsBox.setOrientation(LinearLayout.VERTICAL);
        List<ColRow> rows = new ArrayList<>();
        ColRow first = newColRow(rows, colsBox, true);
        rows.add(first);
        colsBox.addView(first.view, DbUi.lpMargin(this, -1, -2, 0, 0, 0, 8));

        TextView hint = DbUi.label(this, "PK = primary key · AI = auto increment · default: 0, 'text' or CURRENT_TIMESTAMP",
                11, R.color.np_muted, false);

        new DbUi.Dlg(this, "New table")
                .add(tableName)
                .add(DbUi.label(this, "Columns", 13, R.color.np_muted, true), DbUi.lpMargin(this, -1, -2, 0, 14, 0, 6))
                .add(colsBox)
                .add(DbUi.button(this, "+ Add column", DbUi.BTN_OUTLINE, v -> {
                    ColRow r = newColRow(rows, colsBox, false);
                    rows.add(r);
                    colsBox.addView(r.view, DbUi.lpMargin(this, -1, -2, 0, 0, 0, 8));
                    r.name.requestFocus();
                }))
                .add(hint, DbUi.lpMargin(this, -1, -2, 0, 8, 0, 0))
                .focus(tableName)
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Create", DbUi.BTN_ACCENT, d -> {
                    List<DbEngine.ColDef> defs = new ArrayList<>();
                    for (ColRow r : rows) defs.add(r.def());
                    String name = tableName.getText().toString();
                    try {
                        DbEngine.buildCreateTable(name, defs); // validate before going to the worker
                    } catch (IllegalArgumentException e) {
                        d.error(e.getMessage());
                        return;
                    }
                    d.busy(true);
                    async(() -> {
                        eng.createTable(name, defs);
                        return name.trim();
                    }, created -> {
                        d.dismiss();
                        toast("Table created");
                        reloadTablesTab();
                    }, msg -> {
                        d.busy(false);
                        d.error(msg);
                    });
                })
                .show();
    }

    // ---------------------------------------------------------------------- SQL tab

    private View buildSqlTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(10), dp(12), dp(8));

        EditText editor = new EditText(this);
        editor.setHint("Write SQL here. Separate several statements with ;");
        editor.setHintTextColor(DbUi.col(this, R.color.np_muted));
        editor.setTextColor(DbUi.col(this, R.color.np_text_strong));
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setMinLines(5);
        editor.setMaxLines(9);
        editor.setHorizontallyScrolling(false);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setPadding(dp(12), dp(10), dp(12), dp(10));
        editor.setBackground(DbUi.rect(this, DbUi.col(this, R.color.np_surface), DbUi.col(this, R.color.np_border), 14));
        editor.setText(sqlDraft);
        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { sqlDraft = s.toString(); }
        });

        // snippet chips
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        chipScroll.addView(chips);
        String[][] snippets = {
                {"SELECT", "SELECT * FROM @T;"},
                {"INSERT", "INSERT INTO @T (column1, column2) VALUES ('value1', 'value2');"},
                {"UPDATE", "UPDATE @T SET column1 = 'value' WHERE id = 1;"},
                {"DELETE", "DELETE FROM @T WHERE id = 1;"},
                {"CREATE TABLE", "CREATE TABLE @T (\n  id INTEGER PRIMARY KEY AUTOINCREMENT,\n  name TEXT NOT NULL\n);"},
                {"ALTER", "ALTER TABLE @T ADD COLUMN new_column TEXT;"},
                {"INDEX", "CREATE INDEX idx_@T_column1 ON @T (column1);"},
                {"PRAGMA", "PRAGMA table_info(@T);"},
                {"DUAL", "SELECT 'Hello' AS greeting, datetime('now') AS now, sqlite_version() AS version FROM dual;"},
                {"DROP", "DROP TABLE @T;"},
        };
        for (String[] sn : snippets) {
            TextView chip = DbUi.button(this, sn[0], DbUi.BTN_OUTLINE, v -> {
                String table = knownObjects.isEmpty() ? "table_name" : knownObjects.get(0).name;
                String text = sn[1].replace("@T", table);
                int start = Math.max(editor.getSelectionStart(), 0);
                Editable e = editor.getText();
                String prefix = (e.length() > 0 && start > 0 && e.charAt(start - 1) != '\n') ? "\n" : "";
                e.insert(start, prefix + text + "\n");
            });
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            chip.setMinHeight(dp(32));
            chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            chips.addView(chip, DbUi.lpMargin(this, -2, -2, 0, 0, 6, 0));
        }

        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        ScrollView resultScroll = new ScrollView(this);
        resultScroll.addView(results, new FrameLayout.LayoutParams(-1, -2));
        results.addView(DbUi.label(this, "Results appear here. Select part of the text to run only that part.",
                13, R.color.np_muted, false));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        TextView run = DbUi.button(this, "▶  Run", DbUi.BTN_ACCENT, null);
        run.setOnClickListener(v -> {
            if (sqlRunning) return;
            int a = editor.getSelectionStart(), b = editor.getSelectionEnd();
            String all = editor.getText().toString();
            String script = (a >= 0 && b > a) ? all.substring(a, b) : all;
            runScript(script, results, resultScroll, run);
        });
        buttons.addView(run);
        buttons.addView(DbUi.button(this, "History", DbUi.BTN_OUTLINE, v -> showHistory(editor)), DbUi.lpMargin(this, -2, -2, 8, 0, 0, 0));
        buttons.addView(DbUi.button(this, "Clear", DbUi.BTN_TEXT, v -> {
            editor.setText("");
            results.removeAllViews();
        }), DbUi.lpMargin(this, -2, -2, 4, 0, 0, 0));

        col.addView(editor, DbUi.lp(-1, -2));
        col.addView(chipScroll, DbUi.lpMargin(this, -1, -2, 0, 8, 0, 0));
        col.addView(buttons, DbUi.lpMargin(this, -1, -2, 0, 8, 0, 8));
        col.addView(resultScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        return col;
    }

    private void runScript(String script, LinearLayout results, ScrollView resultScroll, TextView runBtn) {
        List<String> statements = SqlUtil.split(script);
        if (statements.isEmpty()) {
            toast("Nothing to run");
            return;
        }
        addHistory(script.trim());
        sqlRunning = true;
        runBtn.setText("Running…");
        runBtn.setAlpha(0.6f);
        results.removeAllViews();
        final DbEngine eng = engine;

        worker.execute(() -> {
            for (int i = 0; i < statements.size(); i++) {
                final String sql = statements.get(i);
                final int number = i + 1;
                DbEngine.Result r = null;
                String error = null;
                try {
                    r = eng.run(sql, MAX_RESULT_ROWS);
                } catch (Throwable t) {
                    error = msgOf(t);
                }
                final DbEngine.Result fr = r;
                final String ferr = error;
                final boolean last = i == statements.size() - 1 || error != null;
                ui.post(() -> {
                    if (!alive) return;
                    results.addView(resultBlock(number, statements.size(), sql, fr, ferr),
                            DbUi.lpMargin(this, -1, -2, 0, 0, 0, 10));
                    if (last) {
                        sqlRunning = false;
                        runBtn.setText("▶  Run");
                        runBtn.setAlpha(1f);
                        if (ferr != null && statements.size() > number) {
                            results.addView(DbUi.label(this, "Stopped: " + (statements.size() - number) + " statement(s) were not run.",
                                    12, R.color.np_muted, false));
                        }
                    }
                });
                if (error != null) break;
            }
        });
    }

    private View resultBlock(int number, int total, String sql, DbEngine.Result r, String error) {
        LinearLayout card = DbUi.card(this);
        String oneLine = sql.replaceAll("\\s+", " ");
        if (oneLine.length() > 90) oneLine = oneLine.substring(0, 90) + "…";
        TextView stmt = DbUi.mono(this, (total > 1 ? number + "/" + total + "  " : "") + oneLine, 11, R.color.np_muted);
        stmt.setSingleLine(true);
        stmt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(stmt);

        if (error != null) {
            TextView t = DbUi.label(this, "✕  " + error, 13, R.color.np_danger, true);
            t.setTextIsSelectable(true);
            card.addView(t, DbUi.lpMargin(this, -1, -2, 0, 6, 0, 0));
            return card;
        }
        String status;
        if (r.isQuery) {
            int n = r.rows.size();
            status = "✓  " + n + (n == 1 ? " row" : " rows") + (r.truncated ? " (first " + MAX_RESULT_ROWS + ")" : "") + " · " + r.ms + " ms";
        } else if (r.affected >= 0) {
            status = "✓  " + r.affected + (r.affected == 1 ? " row" : " rows") + " affected · " + r.ms + " ms";
        } else {
            status = "✓  Done · " + r.ms + " ms";
        }
        card.addView(DbUi.label(this, status, 13, R.color.term_success, true), DbUi.lpMargin(this, -1, -2, 0, 6, 0, 0));
        if (r.isQuery && !r.rows.isEmpty()) {
            View grid = DbUi.grid(this, r.cols, r.rows, 0, true, null, null, -1, true, false);
            card.addView(grid, DbUi.lpMargin(this, -1, -2, 0, 8, 0, 0));
        }
        return card;
    }

    // ---------------------------------------------------------------------- SQL history

    private List<String> loadHistory() {
        List<String> out = new ArrayList<>();
        String raw = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_HISTORY, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) out.add(arr.getString(i));
        } catch (JSONException ignored) {
        }
        return out;
    }

    private void saveHistory(List<String> items) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_HISTORY, new JSONArray(items).toString()).apply();
    }

    private void addHistory(String script) {
        if (script.isEmpty()) return;
        List<String> items = loadHistory();
        items.remove(script);
        items.add(0, script);
        while (items.size() > 30) items.remove(items.size() - 1);
        saveHistory(items);
    }

    private void showHistory(EditText editor) {
        List<String> items = loadHistory();
        DbUi.Dlg d = new DbUi.Dlg(this, "History");
        if (items.isEmpty()) {
            d.message("Statements you run will be listed here.");
        }
        for (String sql : items) {
            TextView t = DbUi.mono(this, sql, 12, R.color.np_text);
            t.setMaxLines(3);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setPadding(dp(12), dp(10), dp(12), dp(10));
            t.setBackground(DbUi.ripple(this, DbUi.rect(this, DbUi.col(this, R.color.np_bg), DbUi.col(this, R.color.np_border), 12)));
            t.setClickable(true);
            t.setOnClickListener(v -> {
                editor.setText(sql);
                editor.setSelection(sql.length());
                d.dismiss();
            });
            d.add(t, DbUi.lpMargin(this, -1, -2, 0, 0, 0, 8));
        }
        if (!items.isEmpty()) {
            d.leftButton("Clear all", DbUi.BTN_DANGER, dd -> {
                saveHistory(new ArrayList<>());
                dd.dismiss();
            });
        }
        d.button("Close", DbUi.BTN_MUTED, null).show();
    }

    // ====================================================================== screen 3: one table

    private void showTable(String name) {
        final DbEngine eng = engine;
        async(() -> eng.meta(name), m -> {
            if (engine != eng) return;
            screen = Screen.TABLE;
            curTable = name;
            curMeta = m;
            tableTab = 0;
            where = "";
            orderCol = null;
            orderAsc = true;
            pageIdx = 0;
            curPage = null;
            drawTableScreen();
        }, msg -> toast(msg));
    }

    private void renderTableScreen() {
        // meta may be stale after structure changes: refresh it, then draw
        final DbEngine eng = engine;
        final String name = curTable;
        async(() -> eng.meta(name), m -> {
            if (engine != eng || screen != Screen.TABLE) return;
            curMeta = m;
            if (orderCol != null && m.col(orderCol) == null) orderCol = null;
            drawTableScreen();
        }, msg -> {
            toast(msg);
            showDb();
        });
    }

    private void drawTableScreen() {
        DbEngine.Meta m = curMeta;
        String kind = m.isView() ? "View" : "Table";
        setHeader(m.name, kind + " · " + m.cols.size() + (m.cols.size() == 1 ? " column" : " columns"),
                iconAction(R.drawable.ic_term_run, "Refresh", v -> renderTableScreen()),
                iconAction(R.drawable.ic_more, "Table actions", this::showTableMenu));
        renderTabs(new String[]{"Data", "Structure"}, tableTab, i -> {
            tableTab = i;
            drawTableScreen();
        });
        setContent(tableTab == 0 ? buildDataTab() : buildStructureTab());
    }

    private void showTableMenu(View anchor) {
        final DbEngine.Meta m = curMeta;
        DbUi.Pop pop = new DbUi.Pop(this);
        if (!m.isView()) {
            pop.add("Rename table", R.drawable.ic_edit, false, () -> showRenameTableDialog(m.name));
            pop.add("Empty table", R.drawable.ic_close, false, () -> confirmEmptyTable(m.name));
        }
        pop.add(m.isView() ? "Drop view" : "Drop table", R.drawable.ic_delete, true, () -> confirmDropObject(m.name, m.isView()));
        pop.show(anchor);
    }

    // ---------------------------------------------------------------------- data tab

    private View buildDataTab() {
        curPage = null;
        FrameLayout frame = new FrameLayout(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        frame.addView(col, new FrameLayout.LayoutParams(-1, -1));

        // filter row
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);
        filterRow.setPadding(dp(12), dp(8), dp(4), dp(8));
        EditText filter = DbUi.input(this, "Filter, e.g. age > 18 AND city = 'Surat'", where);
        filter.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        Runnable apply = () -> {
            where = filter.getText().toString().trim();
            pageIdx = 0;
            loadData();
        };
        filter.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                apply.run();
                return true;
            }
            return false;
        });
        filterRow.addView(filter, new LinearLayout.LayoutParams(0, -2, 1f));
        filterRow.addView(DbUi.iconButton(this, R.drawable.ic_search, R.color.np_accent, "Apply filter", v -> apply.run()));
        col.addView(filterRow, DbUi.lp(-1, -2));

        dataHolder = new FrameLayout(this);
        col.addView(dataHolder, new LinearLayout.LayoutParams(-1, 0, 1f));

        // pager
        LinearLayout pager = new LinearLayout(this);
        pager.setGravity(Gravity.CENTER_VERTICAL);
        pager.setBackgroundColor(DbUi.col(this, R.color.np_bar));
        pager.setPadding(dp(8), dp(4), dp(80), dp(4));
        prevBtn = DbUi.button(this, "◀", DbUi.BTN_TEXT, v -> {
            if (pageIdx > 0) {
                pageIdx--;
                loadData();
            }
        });
        nextBtn = DbUi.button(this, "▶", DbUi.BTN_TEXT, v -> {
            pageIdx++;
            loadData();
        });
        pagerLabel = DbUi.label(this, "", 13, R.color.np_text, false);
        pagerLabel.setGravity(Gravity.CENTER);
        pager.addView(prevBtn);
        pager.addView(pagerLabel, new LinearLayout.LayoutParams(0, -2, 1f));
        pager.addView(nextBtn);
        col.addView(pager, DbUi.lp(-1, -2));

        if (!curMeta.isView()) frame.addView(DbUi.fab(this, v -> showInsertDialog()));
        loadData();
        return frame;
    }

    private void loadData() {
        final int seq = ++loadSeq;
        final DbEngine eng = engine;
        final DbEngine.Meta m = curMeta;
        final String w = where, oc = orderCol;
        final boolean asc = orderAsc;
        final int offset = pageIdx * PAGE_SIZE;
        if (curPage == null) {
            dataHolder.removeAllViews();
            dataHolder.addView(DbUi.label(this, "Loading…", 14, R.color.np_muted, false));
        }
        async(() -> {
            long total = eng.count(m.name, w);
            return new Object[]{total, eng.page(m, w, oc, asc, PAGE_SIZE, offset)};
        }, r -> {
            if (seq != loadSeq || screen != Screen.TABLE || tableTab != 0) return;
            totalRows = (Long) r[0];
            curPage = (DbEngine.Page) r[1];
            if (curPage.rows.isEmpty() && pageIdx > 0 && totalRows > 0) {
                pageIdx = (int) ((totalRows - 1) / PAGE_SIZE); // e.g. last row of the last page was deleted
                loadData();
                return;
            }
            renderGrid();
        }, msg -> {
            if (seq != loadSeq || screen != Screen.TABLE) return;
            dataHolder.removeAllViews();
            LinearLayout box = new LinearLayout(this);
            box.setPadding(dp(16), dp(16), dp(16), dp(16));
            showError(box, msg);
            dataHolder.addView(box);
            pagerLabel.setText("");
            prevBtn.setEnabled(false);
            nextBtn.setEnabled(false);
        });
    }

    private void renderGrid() {
        dataHolder.removeAllViews();
        final DbEngine.Page page = curPage;
        int offset = pageIdx * PAGE_SIZE;
        if (page.rows.isEmpty()) {
            String hint = where.isEmpty() ? (curMeta.isView() ? "This view returns no rows." : "Tap + to insert the first row.")
                    : "No rows match the filter.";
            dataHolder.addView(emptyState(R.drawable.ic_table, "No rows", hint));
        } else {
            int sortIdx = orderCol == null ? -1 : page.cols.indexOf(orderCol);
            View grid = DbUi.grid(this, page.cols, page.rows, offset, true,
                    curMeta.isView() ? null : this::showEditDialog, this::onHeaderClick, sortIdx, orderAsc, true);
            dataHolder.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        }
        long from = page.rows.isEmpty() ? 0 : offset + 1;
        long to = offset + page.rows.size();
        pagerLabel.setText(page.rows.isEmpty() ? "0 rows" : from + "–" + to + " of " + totalRows);
        prevBtn.setEnabled(pageIdx > 0);
        prevBtn.setAlpha(pageIdx > 0 ? 1f : 0.35f);
        boolean more = to < totalRows;
        nextBtn.setEnabled(more);
        nextBtn.setAlpha(more ? 1f : 0.35f);
        subtitleView.setText((curMeta.isView() ? "View" : "Table") + " · " + totalRows + (totalRows == 1 ? " row" : " rows")
                + " · " + curMeta.cols.size() + (curMeta.cols.size() == 1 ? " column" : " columns"));
    }

    /** Tap on a header: ascending, then descending, then unsorted. */
    private void onHeaderClick(int colIdx) {
        String name = curPage.cols.get(colIdx);
        if (!name.equals(orderCol)) {
            orderCol = name;
            orderAsc = true;
        } else if (orderAsc) {
            orderAsc = false;
        } else {
            orderCol = null;
            orderAsc = true;
        }
        pageIdx = 0;
        loadData();
    }

    // ---------------------------------------------------------------------- row forms

    private final class Field {
        DbEngine.Col col;
        EditText input;
        CheckBox nullBox;
        Object original;
        boolean blob;
    }

    private List<Field> buildForm(LinearLayout into, Object[] values, List<String> valueCols) {
        List<Field> fields = new ArrayList<>();
        boolean editing = values != null;
        for (DbEngine.Col c : curMeta.cols) {
            Field f = new Field();
            f.col = c;
            int vi = editing ? valueCols.indexOf(c.name) : -1;
            f.original = vi >= 0 ? values[vi] : null;
            f.blob = f.original instanceof byte[];

            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.addView(DbUi.label(this, c.name, 13, R.color.np_text_strong, true));
            if (!c.type.isEmpty()) line.addView(DbUi.label(this, "  " + c.type, 12, R.color.np_muted, false));
            if (c.pk > 0) line.addView(DbUi.chip(this, "PK", R.color.np_accent), DbUi.lpMargin(this, -2, -2, 8, 0, 0, 0));
            if (c.notNull && c.pk == 0) line.addView(DbUi.chip(this, "NOT NULL", R.color.np_muted), DbUi.lpMargin(this, -2, -2, 8, 0, 0, 0));
            into.addView(line, DbUi.lpMargin(this, -1, -2, 0, 12, 0, 4));

            f.input = DbUi.input(this, "", "");
            String aff = SqlUtil.affinity(c.type);
            if (aff.equals("INTEGER")) {
                f.input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
            } else if (aff.equals("REAL")) {
                f.input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            } else {
                f.input.setSingleLine(false);
                f.input.setMaxLines(4);
                f.input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            }
            if (f.blob) {
                f.input.setText(DbUi.fmt(f.original));
                f.input.setEnabled(false);
            } else if (editing) {
                if (f.original != null) f.input.setText(String.valueOf(f.original));
            } else if (c.dflt != null) {
                f.input.setHint("default: " + c.dflt);
            } else if (c.pk > 0 && curMeta.pkCols.size() == 1 && aff.equals("INTEGER")) {
                f.input.setHint("auto");
            } else {
                f.input.setHint(c.notNull ? "required" : "empty = NULL");
            }
            into.addView(f.input, DbUi.lp(-1, -2));

            if (editing && !f.blob) {
                CheckBox cb = new CheckBox(this);
                cb.setText("NULL");
                cb.setTextColor(DbUi.col(this, R.color.np_muted));
                cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                cb.setButtonTintList(android.content.res.ColorStateList.valueOf(DbUi.col(this, R.color.np_accent)));
                cb.setOnCheckedChangeListener((b, checked) -> {
                    f.input.setEnabled(!checked);
                    f.input.setAlpha(checked ? 0.5f : 1f);
                    if (checked) f.input.setText("");
                });
                cb.setChecked(f.original == null);
                f.nullBox = cb;
                into.addView(cb, DbUi.lp(-2, -2));
            }
            fields.add(f);
        }
        return fields;
    }

    private static boolean sameValue(Object a, Object b) {
        if (a == null || b == null) return a == b;
        return String.valueOf(a).equals(String.valueOf(b));
    }

    private List<DbEngine.Change> collectChanges(List<Field> fields, boolean insert) {
        List<DbEngine.Change> out = new ArrayList<>();
        for (Field f : fields) {
            if (f.blob) continue;
            String text = f.input.getText().toString();
            boolean textual = SqlUtil.affinity(f.col.type).equals("TEXT");
            if (insert) {
                if (text.isEmpty()) continue; // let the default / auto value apply
                out.add(new DbEngine.Change(f.col.name, SqlUtil.coerce(text, f.col.type)));
            } else {
                Object nv;
                if (f.nullBox != null && f.nullBox.isChecked()) nv = null;
                else if (text.isEmpty() && !textual) nv = null;
                else nv = SqlUtil.coerce(text, f.col.type);
                if (!sameValue(f.original, nv)) out.add(new DbEngine.Change(f.col.name, nv));
            }
        }
        return out;
    }

    private void showInsertDialog() {
        final DbEngine eng = engine;
        final DbEngine.Meta m = curMeta;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        List<Field> fields = buildForm(form, null, null);
        new DbUi.Dlg(this, "Insert row into " + m.name)
                .add(form)
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Insert", DbUi.BTN_ACCENT, d -> {
                    List<DbEngine.Change> changes = collectChanges(fields, true);
                    d.busy(true);
                    async(() -> eng.insertRow(m, changes), id -> {
                        d.dismiss();
                        toast("Row inserted");
                        if (orderCol == null) pageIdx = 1_000_000; // jump to the page holding the new row
                        loadData();
                    }, msg -> {
                        d.busy(false);
                        d.error(msg);
                    });
                })
                .show();
    }

    private void showEditDialog(int rowIdx) {
        final DbEngine eng = engine;
        final DbEngine.Meta m = curMeta;
        final DbEngine.Page page = curPage;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        List<Field> fields = buildForm(form, page.rows.get(rowIdx), page.cols);
        new DbUi.Dlg(this, "Edit row")
                .add(form)
                .leftButton("Delete", DbUi.BTN_DANGER, d -> {
                    d.dismiss();
                    confirmDeleteRow(rowIdx);
                })
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Save", DbUi.BTN_ACCENT, d -> {
                    List<DbEngine.Change> changes = collectChanges(fields, false);
                    if (changes.isEmpty()) {
                        d.dismiss();
                        toast("No changes");
                        return;
                    }
                    d.busy(true);
                    async(() -> eng.updateRow(m, page, rowIdx, changes), n -> {
                        d.dismiss();
                        toast("Row updated");
                        loadData();
                    }, msg -> {
                        d.busy(false);
                        d.error(msg);
                    });
                })
                .show();
    }

    private void confirmDeleteRow(int rowIdx) {
        final DbEngine eng = engine;
        final DbEngine.Meta m = curMeta;
        final DbEngine.Page page = curPage;
        new DbUi.Dlg(this, "Delete row?")
                .message("This row will be deleted permanently.")
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Delete", DbUi.BTN_DANGER, d -> {
                    d.busy(true);
                    async(() -> eng.deleteRow(m, page, rowIdx), n -> {
                        d.dismiss();
                        toast("Row deleted");
                        loadData();
                    }, msg -> {
                        d.busy(false);
                        d.error(msg);
                    });
                })
                .show();
    }

    // ---------------------------------------------------------------------- structure tab

    private View buildStructureTab() {
        LinearLayout list = new LinearLayout(this);
        ScrollView sv = listScroll(list);
        list.addView(DbUi.label(this, "Loading…", 14, R.color.np_muted, false));
        final DbEngine eng = engine;
        final String name = curTable;
        async(() -> {
            Object[] r = new Object[6];
            r[0] = eng.meta(name);
            r[1] = eng.indexes(name);
            r[2] = eng.foreignKeys(name);
            boolean view = ((DbEngine.Meta) r[0]).isView();
            r[3] = view ? new ArrayList<DbEngine.ColDef>() : eng.describeColumns(name);
            r[4] = view ? new ArrayList<DbEngine.TableConstraint>() : eng.tableConstraints(name);
            r[5] = eng.listObjects();
            return r;
        }, r -> {
            if (engine != eng || screen != Screen.TABLE || tableTab != 1) return;
            @SuppressWarnings("unchecked") List<DbEngine.IndexInfo> idx = (List<DbEngine.IndexInfo>) r[1];
            @SuppressWarnings("unchecked") List<DbEngine.FkInfo> fks = (List<DbEngine.FkInfo>) r[2];
            @SuppressWarnings("unchecked") List<DbEngine.ColDef> defs = (List<DbEngine.ColDef>) r[3];
            @SuppressWarnings("unchecked") List<DbEngine.TableConstraint> tcs = (List<DbEngine.TableConstraint>) r[4];
            @SuppressWarnings("unchecked") List<DbEngine.ObjInfo> objs = (List<DbEngine.ObjInfo>) r[5];
            knownObjects = objs;
            curMeta = (DbEngine.Meta) r[0];
            fillStructure(list, curMeta, defs, idx, fks, tcs);
        }, msg -> showError(list, msg));
        return sv;
    }

    private TextView sectionTitle(String text) {
        TextView t = DbUi.label(this, text, 13, R.color.np_muted, true);
        t.setAllCaps(true);
        t.setLetterSpacing(0.06f);
        return t;
    }

    private void fillStructure(LinearLayout list, DbEngine.Meta m, List<DbEngine.ColDef> defs, List<DbEngine.IndexInfo> indexes,
                               List<DbEngine.FkInfo> fks, List<DbEngine.TableConstraint> constraints) {
        list.removeAllViews();

        if (!m.isView()) {
            LinearLayout actions = new LinearLayout(this);
            actions.addView(DbUi.button(this, "+ Add column", DbUi.BTN_OUTLINE, v -> showColumnEditor(m, defs, null)));
            actions.addView(DbUi.button(this, "+ Create index", DbUi.BTN_OUTLINE, v -> showCreateIndexDialog(m)),
                    DbUi.lpMargin(this, -2, -2, 8, 0, 0, 0));
            list.addView(actions, DbUi.lpMargin(this, -1, -2, 0, 0, 0, 14));
        }

        list.addView(sectionTitle("Columns (" + m.cols.size() + ")"), DbUi.lpMargin(this, -1, -2, 2, 0, 0, 8));
        if (!m.isView()) {
            list.addView(DbUi.label(this, "Tap a column to change its name, type or constraints.", 12, R.color.np_muted, false),
                    DbUi.lpMargin(this, -1, -2, 2, 0, 0, 8));
        }
        for (DbEngine.Col c : m.cols) {
            DbEngine.ColDef def = null;
            for (DbEngine.ColDef d : defs) if (c.name.equals(d.oldName)) def = d;
            final DbEngine.ColDef editing = def;

            LinearLayout card = rowCard();
            LinearLayout text = new LinearLayout(this);
            text.setOrientation(LinearLayout.VERTICAL);
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.addView(DbUi.label(this, c.name, 15, R.color.np_text_strong, true));
            if (!c.type.isEmpty()) line.addView(DbUi.label(this, "  " + c.type, 13, R.color.np_muted, false));
            text.addView(line);
            LinearLayout badges = new LinearLayout(this);
            badges.setGravity(Gravity.CENTER_VERTICAL);
            if (c.pk > 0) badges.addView(DbUi.chip(this, "PRIMARY KEY", R.color.np_accent), DbUi.lpMargin(this, -2, -2, 0, 0, 6, 0));
            if (def != null && def.autoInc) badges.addView(DbUi.chip(this, "AUTOINCREMENT", R.color.np_accent), DbUi.lpMargin(this, -2, -2, 0, 0, 6, 0));
            if (c.notNull) badges.addView(DbUi.chip(this, "NOT NULL", R.color.np_muted), DbUi.lpMargin(this, -2, -2, 0, 0, 6, 0));
            if (def != null && def.unique) badges.addView(DbUi.chip(this, "UNIQUE", R.color.np_muted), DbUi.lpMargin(this, -2, -2, 0, 0, 6, 0));
            if (c.dflt != null) badges.addView(DbUi.chip(this, "DEFAULT " + c.dflt, R.color.np_muted), DbUi.lpMargin(this, -2, -2, 0, 0, 6, 0));
            if (def != null && !def.fkTable.isEmpty()) {
                badges.addView(DbUi.chip(this, "→ " + def.fkTable + (def.fkColumn.isEmpty() ? "" : "(" + def.fkColumn + ")"), R.color.np_accent),
                        DbUi.lpMargin(this, -2, -2, 0, 0, 6, 0));
            }
            if (badges.getChildCount() > 0) {
                HorizontalScrollView hs = new HorizontalScrollView(this);
                hs.setHorizontalScrollBarEnabled(false);
                hs.addView(badges);
                text.addView(hs, DbUi.lpMargin(this, -2, -2, 0, 6, 0, 0));
            }
            card.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));
            if (!m.isView() && editing != null) {
                card.addView(DbUi.iconView(this, R.drawable.ic_edit, R.color.np_muted, 18));
                card.setOnClickListener(v -> showColumnEditor(m, defs, editing));
            }
            list.addView(card, DbUi.lpMargin(this, -1, -2, 0, 0, 0, 8));
        }

        if (!constraints.isEmpty()) {
            list.addView(sectionTitle("Table constraints (" + constraints.size() + ")"), DbUi.lpMargin(this, -1, -2, 2, 12, 0, 8));
            for (DbEngine.TableConstraint tc : constraints) {
                LinearLayout card = rowCard();
                TextView t = DbUi.mono(this, tc.text, 12, R.color.np_text);
                card.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
                card.addView(DbUi.iconView(this, R.drawable.ic_close, R.color.np_muted, 18));
                card.setOnClickListener(v -> confirmRemoveConstraint(m, tc));
                list.addView(card, DbUi.lpMargin(this, -1, -2, 0, 0, 0, 8));
            }
        }

        if (!m.isView()) {
            list.addView(sectionTitle("Indexes (" + indexes.size() + ")"), DbUi.lpMargin(this, -1, -2, 2, 12, 0, 8));
            if (indexes.isEmpty()) {
                list.addView(DbUi.label(this, "No indexes", 13, R.color.np_muted, false), DbUi.lpMargin(this, -1, -2, 2, 0, 0, 8));
            }
            for (DbEngine.IndexInfo ix : indexes) {
                LinearLayout card = rowCard();
                LinearLayout text = new LinearLayout(this);
                text.setOrientation(LinearLayout.VERTICAL);
                TextView n = DbUi.label(this, ix.name, 14, R.color.np_text_strong, true);
                n.setSingleLine(true);
                n.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                text.addView(n);
                text.addView(DbUi.label(this, "(" + String.join(", ", ix.cols) + ")", 12, R.color.np_muted, false));
                card.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));
                if (ix.unique) card.addView(DbUi.chip(this, "UNIQUE", R.color.np_accent), DbUi.lpMargin(this, -2, -2, 6, 0, 0, 0));
                if (ix.isAuto()) card.addView(DbUi.chip(this, "AUTO", R.color.np_muted), DbUi.lpMargin(this, -2, -2, 6, 0, 0, 0));
                else card.setOnClickListener(v -> confirmDropIndex(ix.name));
                list.addView(card, DbUi.lpMargin(this, -1, -2, 0, 0, 0, 8));
            }
        }

        if (!fks.isEmpty()) {
            list.addView(sectionTitle("Foreign keys (" + fks.size() + ")"), DbUi.lpMargin(this, -1, -2, 2, 12, 0, 8));
            for (DbEngine.FkInfo fk : fks) {
                LinearLayout card = DbUi.card(this);
                card.addView(DbUi.label(this, fk.from + "  →  " + fk.table + (fk.to.isEmpty() ? "" : "(" + fk.to + ")"),
                        14, R.color.np_text_strong, true));
                card.addView(DbUi.label(this, "ON UPDATE " + fk.onUpdate + " · ON DELETE " + fk.onDelete, 12, R.color.np_muted, false));
                list.addView(card, DbUi.lpMargin(this, -1, -2, 0, 0, 0, 8));
            }
        }

        if (m.sql != null && !m.sql.isEmpty()) {
            list.addView(sectionTitle("SQL"), DbUi.lpMargin(this, -1, -2, 2, 12, 0, 8));
            TextView sql = DbUi.mono(this, m.sql, 12, R.color.np_text);
            sql.setTextIsSelectable(true);
            sql.setPadding(dp(12), dp(10), dp(12), dp(10));
            sql.setBackground(DbUi.rect(this, DbUi.col(this, R.color.np_surface), DbUi.col(this, R.color.np_border), 14));
            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.addView(sql);
            list.addView(hs, DbUi.lp(-1, -2));
        }
    }

    private void reloadStructure() {
        if (screen == Screen.TABLE) renderTableScreen();
    }

    // ---------------------------------------------------------------------- column editor

    private static final String[] FK_ACTIONS = {"NO ACTION", "CASCADE", "SET NULL", "SET DEFAULT", "RESTRICT"};

    /** A button showing a value (kept in its tag) that opens a custom menu of choices. */
    private TextView choiceButton(String initial, String emptyText) {
        TextView t = DbUi.label(this, "", 14, R.color.np_text_strong, true);
        t.setTag(initial);
        t.setText((initial.isEmpty() ? emptyText : initial) + " ▾");
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(10), dp(12), dp(10));
        t.setBackground(DbUi.ripple(this, DbUi.rect(this, DbUi.col(this, R.color.np_bg), DbUi.col(this, R.color.np_border), 12)));
        t.setClickable(true);
        return t;
    }

    private void setChoice(TextView t, String value, String emptyText) {
        t.setTag(value);
        t.setText((value.isEmpty() ? emptyText : value) + " ▾");
    }

    /**
     * Edit an existing column or add a new one: name, type, PRIMARY KEY, AUTOINCREMENT, NOT NULL, UNIQUE,
     * DEFAULT, CHECK and FOREIGN KEY. Saving rebuilds the table (rows are kept).
     */
    private void showColumnEditor(DbEngine.Meta m, List<DbEngine.ColDef> all, DbEngine.ColDef existing) {
        final DbEngine eng = engine;
        final String table = m.name;
        final boolean isNew = existing == null;
        final DbEngine.ColDef start = isNew ? new DbEngine.ColDef() : existing.copy();

        EditText name = DbUi.input(this, "Column name", start.name);
        TextView type = typeButton(isNew ? "TEXT" : start.type, null);
        Toggle pk = toggle("PK", start.pk, null);
        Toggle ai = toggle("AI", start.autoInc, null);
        Toggle nn = toggle("NOT NULL", start.notNull, null);
        Toggle uq = toggle("UNIQUE", start.unique, null);
        pk.setOnClickListener(v -> {
            setToggle(pk, !pk.on);
            if (!pk.on) setToggle(ai, false);
        });
        ai.setOnClickListener(v -> {
            setToggle(ai, !ai.on);
            if (ai.on) {
                setToggle(pk, true);
                setTypeText(type, "INTEGER");
            }
        });
        EditText dflt = DbUi.input(this, "Default value (optional)", start.dflt);
        EditText check = DbUi.input(this, "New CHECK, e.g. age >= 0 (optional)", "");

        // foreign key
        TextView fkTable = choiceButton(start.fkTable, "None");
        TextView fkCol = choiceButton(start.fkColumn, "column");
        TextView fkAct = choiceButton(start.fkOnDelete.isEmpty() ? "NO ACTION" : start.fkOnDelete.toUpperCase(), "NO ACTION");
        final List<String> refCols = new ArrayList<>();
        LinearLayout fkDetails = new LinearLayout(this);
        fkDetails.setGravity(Gravity.CENTER_VERTICAL);
        fkDetails.addView(fkCol);
        fkDetails.addView(DbUi.label(this, "  ON DELETE ", 12, R.color.np_muted, false));
        fkDetails.addView(fkAct);
        fkDetails.setVisibility(start.fkTable.isEmpty() ? View.GONE : View.VISIBLE);

        Runnable loadRefCols = () -> {
            final String ref = (String) fkTable.getTag();
            if (ref.isEmpty()) return;
            async(() -> eng.meta(ref), rm -> {
                refCols.clear();
                for (DbEngine.Col rc : rm.cols) refCols.add(rc.name);
                String current = (String) fkCol.getTag();
                if (current.isEmpty() || !refCols.contains(current)) {
                    setChoice(fkCol, rm.pkCols.isEmpty() ? (refCols.isEmpty() ? "" : refCols.get(0)) : rm.pkCols.get(0), "column");
                }
            }, msg -> toast(msg));
        };
        if (!start.fkTable.isEmpty()) loadRefCols.run();

        fkTable.setOnClickListener(v -> {
            DbUi.Pop pop = new DbUi.Pop(this).add("None", () -> {
                setChoice(fkTable, "", "None");
                setChoice(fkCol, "", "column");
                fkDetails.setVisibility(View.GONE);
            });
            for (DbEngine.ObjInfo o : knownObjects) {
                if (o.isView()) continue;
                pop.add(o.name, R.drawable.ic_table, false, () -> {
                    setChoice(fkTable, o.name, "None");
                    setChoice(fkCol, "", "column");
                    fkDetails.setVisibility(View.VISIBLE);
                    loadRefCols.run();
                });
            }
            pop.show(fkTable, Gravity.START);
        });
        fkCol.setOnClickListener(v -> {
            if (refCols.isEmpty()) {
                toast("Loading columns…");
                return;
            }
            DbUi.Pop pop = new DbUi.Pop(this);
            for (String rc : refCols) pop.add(rc, () -> setChoice(fkCol, rc, "column"));
            pop.show(fkCol, Gravity.START);
        });
        fkAct.setOnClickListener(v -> {
            DbUi.Pop pop = new DbUi.Pop(this);
            for (String act : FK_ACTIONS) pop.add(act, () -> setChoice(fkAct, act, "NO ACTION"));
            pop.show(fkAct, Gravity.START);
        });

        LinearLayout typeRow = new LinearLayout(this);
        typeRow.setGravity(Gravity.CENTER_VERTICAL);
        typeRow.addView(DbUi.label(this, "Type  ", 13, R.color.np_muted, true));
        typeRow.addView(type);

        LinearLayout flags = new LinearLayout(this);
        flags.setGravity(Gravity.CENTER_VERTICAL);
        for (Toggle t : new Toggle[]{pk, ai, nn, uq}) flags.addView(t, DbUi.lpMargin(this, -2, -2, 0, 0, 6, 0));
        HorizontalScrollView flagScroll = new HorizontalScrollView(this);
        flagScroll.setHorizontalScrollBarEnabled(false);
        flagScroll.addView(flags);

        LinearLayout fkRow = new LinearLayout(this);
        fkRow.setGravity(Gravity.CENTER_VERTICAL);
        fkRow.addView(fkTable);

        DbUi.Dlg dlg = new DbUi.Dlg(this, isNew ? "Add column" : "Edit column")
                .add(name)
                .add(typeRow, DbUi.lpMargin(this, -1, -2, 0, 10, 0, 0))
                .add(flagScroll, DbUi.lpMargin(this, -1, -2, 0, 10, 0, 0))
                .add(dflt, DbUi.lpMargin(this, -1, -2, 0, 10, 0, 0))
                .add(check, DbUi.lpMargin(this, -1, -2, 0, 10, 0, 0))
                .add(DbUi.label(this, "References (FOREIGN KEY)", 13, R.color.np_muted, true), DbUi.lpMargin(this, -1, -2, 0, 14, 0, 6))
                .add(fkRow)
                .add(fkDetails, DbUi.lpMargin(this, -1, -2, 0, 8, 0, 0))
                .add(DbUi.label(this, isNew
                                ? "A NOT NULL column needs a default value when the table already has rows."
                                : "Saving rebuilds the table and keeps all rows. If existing data breaks a new rule, nothing is changed and the error is shown.",
                        11, R.color.np_muted, false), DbUi.lpMargin(this, -1, -2, 0, 12, 0, 0));
        if (!isNew) {
            dlg.leftButton("Drop", DbUi.BTN_DANGER, d -> {
                d.dismiss();
                confirmDropColumn(start.oldName);
            });
        }
        dlg.focus(name)
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Save", DbUi.BTN_ACCENT, d -> {
                    DbEngine.ColDef def = start.copy();
                    def.name = name.getText().toString().trim();
                    def.type = typeOf(type);
                    def.pk = pk.on;
                    def.autoInc = ai.on;
                    def.notNull = nn.on;
                    def.unique = uq.on && !pk.on;
                    def.pkOrder = 0;
                    def.dflt = dflt.getText().toString().trim();
                    def.check = check.getText().toString().trim();
                    def.fkTable = (String) fkTable.getTag();
                    def.fkColumn = def.fkTable.isEmpty() ? "" : (String) fkCol.getTag();
                    def.fkOnDelete = def.fkTable.isEmpty() ? "" : (String) fkAct.getTag();
                    if (!def.fkTable.equals(start.fkTable) || !def.fkColumn.equals(start.fkColumn)) def.fkOnUpdate = "";
                    if (def.name.isEmpty()) {
                        d.error("Column name is empty");
                        return;
                    }
                    final boolean simpleAdd = isNew && !def.pk && !def.unique && def.fkTable.isEmpty() && def.check.isEmpty();
                    final List<DbEngine.ColDef> specs = new ArrayList<>();
                    for (DbEngine.ColDef other : all) {
                        if (!isNew && other.oldName.equals(start.oldName)) specs.add(def);
                        else specs.add(other.copy());
                    }
                    if (isNew) specs.add(def);
                    d.busy(true);
                    async(() -> {
                        if (simpleAdd) eng.addColumn(table, def);
                        else eng.alterTable(table, specs, new HashSet<String>());
                        return true;
                    }, ok -> {
                        d.dismiss();
                        toast(isNew ? "Column added" : "Column updated");
                        if (!isNew && start.oldName.equals(orderCol)) orderCol = null;
                        reloadStructure();
                    }, msg -> {
                        d.busy(false);
                        d.error(msg);
                    });
                })
                .show();
    }

    private void confirmRemoveConstraint(DbEngine.Meta m, DbEngine.TableConstraint tc) {
        final DbEngine eng = engine;
        new DbUi.Dlg(this, "Remove constraint?")
                .message(tc.text + "\n\nThe table is rebuilt without it. Rows are kept.")
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Remove", DbUi.BTN_DANGER, d -> {
                    d.busy(true);
                    async(() -> {
                        Set<String> remove = new HashSet<>();
                        remove.add(tc.text);
                        eng.alterTable(m.name, eng.describeColumns(m.name), remove);
                        return true;
                    }, ok -> {
                        d.dismiss();
                        toast("Constraint removed");
                        reloadStructure();
                    }, msg -> {
                        d.busy(false);
                        d.error(msg);
                    });
                })
                .show();
    }

    private void confirmDropColumn(String column) {
        final DbEngine eng = engine;
        final String table = curTable;
        new DbUi.Dlg(this, "Drop column?")
                .message("Column \"" + column + "\" and all of its values will be deleted permanently.")
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Drop", DbUi.BTN_DANGER, d -> {
                    d.busy(true);
                    async(() -> eng.dropColumn(table, column), rebuilt -> {
                        d.dismiss();
                        toast("Column dropped");
                        if (column.equals(orderCol)) orderCol = null;
                        reloadStructure();
                    }, msg -> {
                        d.busy(false);
                        d.error(msg);
                    });
                })
                .show();
    }

    private void showCreateIndexDialog(DbEngine.Meta m) {
        final DbEngine eng = engine;
        EditText name = DbUi.input(this, "Index name (optional)", "");
        LinearLayout boxes = new LinearLayout(this);
        boxes.setOrientation(LinearLayout.VERTICAL);
        List<CheckBox> checks = new ArrayList<>();
        for (DbEngine.Col c : m.cols) {
            CheckBox cb = new CheckBox(this);
            cb.setText(c.name);
            cb.setTextColor(DbUi.col(this, R.color.np_text));
            cb.setButtonTintList(android.content.res.ColorStateList.valueOf(DbUi.col(this, R.color.np_accent)));
            checks.add(cb);
            boxes.addView(cb);
        }
        Toggle unique = toggle("UNIQUE", false, null);
        new DbUi.Dlg(this, "Create index")
                .add(name)
                .add(DbUi.label(this, "Columns", 13, R.color.np_muted, true), DbUi.lpMargin(this, -1, -2, 0, 12, 0, 4))
                .add(boxes)
                .add(unique, DbUi.lpMargin(this, -2, -2, 0, 10, 0, 0))
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Create", DbUi.BTN_ACCENT, d -> {
                    List<String> cols = new ArrayList<>();
                    for (int i = 0; i < checks.size(); i++) if (checks.get(i).isChecked()) cols.add(m.cols.get(i).name);
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) n = "idx_" + m.name + "_" + String.join("_", cols);
                    final String indexName = n;
                    d.busy(true);
                    async(() -> {
                        eng.createIndex(m.name, indexName, cols, unique.on);
                        return true;
                    }, ok -> {
                        d.dismiss();
                        toast("Index created");
                        reloadStructure();
                    }, msg -> {
                        d.busy(false);
                        d.error(msg);
                    });
                })
                .show();
    }

    private void confirmDropIndex(String indexName) {
        final DbEngine eng = engine;
        new DbUi.Dlg(this, "Drop index?")
                .message("Index \"" + indexName + "\" will be removed. Table data is not affected.")
                .button("Cancel", DbUi.BTN_MUTED, null)
                .button("Drop", DbUi.BTN_DANGER, d -> {
                    d.busy(true);
                    async(() -> {
                        eng.dropIndex(indexName);
                        return true;
                    }, ok -> {
                        d.dismiss();
                        toast("Index dropped");
                        reloadStructure();
                    }, msg -> {
                        d.busy(false);
                        d.error(msg);
                    });
                })
                .show();
    }
}
