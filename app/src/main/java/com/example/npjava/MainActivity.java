package com.example.npjava;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.BaseAdapter;
import android.util.TypedValue;
import android.view.inputmethod.InputMethodManager;
import android.widget.ListPopupWindow;
import android.content.res.Configuration;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ImageButton;
import androidx.appcompat.widget.PopupMenu;
import android.view.Menu;
import android.view.MenuItem;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import android.Manifest;
import android.content.pm.PackageManager;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;
import androidx.viewpager2.adapter.FragmentStateAdapter;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import io.github.rosemoe.sora.langs.java.JavaLanguage;
import io.github.rosemoe.sora.text.Content;
import io.github.rosemoe.sora.widget.EditorSearcher;
import io.github.rosemoe.sora.util.IntPair;
import io.github.rosemoe.sora.util.LongArrayList;
import io.github.rosemoe.sora.event.PublishSearchResultEvent;
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme;
import io.github.rosemoe.sora.widget.CodeEditor;
import io.github.rosemoe.sora.widget.SelectionMovement;
import io.github.rosemoe.sora.widget.schemes.SchemeDarcula;
import com.example.npjava.databinding.ActivityMainBinding;

import org.eclipse.jdt.internal.compiler.batch.Main;
import com.android.dx.command.dexer.Main.Arguments;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import dalvik.system.DexClassLoader;

public class MainActivity extends AppCompatActivity {

    private ActivityMainBinding binding;
    private File androidJarFile;
    private PipedOutputStream pipedOutputStream;

    private final Set<String> expandedPaths = new HashSet<>();
    private final List<FileItem> fileItems = new ArrayList<>();
    private boolean isSelectionMode = false;
    private final Set<String> selectedPaths = new HashSet<>();

    private static class FileItem {
        File file;
        int depth;
        boolean isDirectory;
        boolean isExpanded;

        FileItem(File file, int depth, boolean isExpanded) {
            this.file = file;
            this.depth = depth;
            this.isDirectory = file.isDirectory();
            this.isExpanded = isExpanded;
        }
    }

    // Terminal UI components (Dialog ke liye)
    private EditText dialogTerminalView;
    private ScrollView terminalScrollView;
    private TextView terminalStatusView;
    private int outputEndIndex = 0;
    private boolean isInternalChange = false;
    private boolean isProgramRunning = false;

    private void showKeyboardForTerminal() {
        if (!isProgramRunning || dialogTerminalView == null) return;
        dialogTerminalView.post(() -> {
            dialogTerminalView.setCursorVisible(true);
            dialogTerminalView.setFocusable(true);
            dialogTerminalView.setFocusableInTouchMode(true);
            dialogTerminalView.requestFocus();
            if (dialogTerminalView.getText().length() >= outputEndIndex) {
                dialogTerminalView.setSelection(dialogTerminalView.getText().length());
            }
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.restartInput(dialogTerminalView);
                imm.showSoftInput(dialogTerminalView, InputMethodManager.SHOW_FORCED);
            }
        });
    }

    private void hideKeyboardForTerminal() {
        if (dialogTerminalView != null) {
            dialogTerminalView.setCursorVisible(false);
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(dialogTerminalView.getWindowToken(), 0);
            }
            dialogTerminalView.clearFocus();
        }
    }

    private final Handler mainHandler_ui = new Handler(Looper.getMainLooper());

    private File npFolder;
    private List<File> openFiles = new ArrayList<>();
    private int currentFileIndex = -1;
    private final java.util.Map<String, String> externalFileUris = new java.util.HashMap<>();

    // ---- Per-file editor state (undo/redo history + cursor), like VS Code ----
    // Har open file ka apna Content object rehta hai (usi me UndoManager hota hai),
    // isliye tab switch karne par us file ki undo/redo history safe rehti hai.
    private static class FileEditorState {
        Content content;
        int line = 0;
        int column = 0;
        FileEditorState(Content content) { this.content = content; }
    }
    private final java.util.Map<String, FileEditorState> fileStates = new java.util.HashMap<>();

    /** Current file ka content + cursor memory me save karo (tab chhodne se pehle). */
    private void stashCurrentEditorState() {
        if (currentFileIndex < 0 || currentFileIndex >= openFiles.size()) return;
        String path = openFiles.get(currentFileIndex).getAbsolutePath();
        try {
            FileEditorState st = new FileEditorState(binding.codeEditor.getText());
            st.line = binding.codeEditor.getCursor().getLeftLine();
            st.column = binding.codeEditor.getCursor().getLeftColumn();
            fileStates.put(path, st);
        } catch (Exception ignored) {}
    }

    /** File ko editor me load karo. Pehle se khuli thi to uski history ke saath wapas aati hai. */
    private void loadFileIntoEditor(File file) {
        String path = file.getAbsolutePath();
        FileEditorState st = fileStates.get(path);
        if (st == null) {
            st = new FileEditorState(new Content(readFile(file)));
            fileStates.put(path, st);
        }
        binding.codeEditor.setText(st.content);
        try {
            Content c = binding.codeEditor.getText();
            int line = Math.max(0, Math.min(st.line, c.getLineCount() - 1));
            int col = Math.max(0, Math.min(st.column, c.getColumnCount(line)));
            binding.codeEditor.setSelection(line, col);
        } catch (Exception ignored) {}
    }

    /** Poora text replace karo, lekin undo history ke saath (setText history mita deta hai). */
    private void replaceWholeTextUndoable(String newText) {
        Content c = binding.codeEditor.getText();
        if (c.toString().equals(newText)) return;
        int lastLine = c.getLineCount() - 1;
        int lastCol = c.getColumnCount(lastLine);
        c.beginBatchEdit();
        try {
            c.replace(0, 0, lastLine, lastCol, newText);
        } finally {
            c.endBatchEdit();
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyOrientationChanges(newConfig.orientation);
    }

    private void applyOrientationChanges(int orientation) {
        if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
            // Hide everything except the editor
            binding.toolbar.setVisibility(View.GONE);
            binding.tabBar.setVisibility(View.GONE);
            binding.bottomDivider.setVisibility(View.GONE);
            binding.bottomBar.setVisibility(View.GONE);
            binding.searchLayout.setVisibility(View.GONE);

            // Set editor to read-only and hide keyboard
            binding.codeEditor.setEditable(false);
            hideKeyboard();

            // Full screen mode - hide status bar and navigation bar for true immersive code viewing
            WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
            controller.hide(WindowInsetsCompat.Type.systemBars());
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            // Show everything back
            binding.toolbar.setVisibility(View.VISIBLE);
            binding.tabBar.setVisibility(View.VISIBLE);
            binding.bottomDivider.setVisibility(View.VISIBLE);
            binding.bottomBar.setVisibility(View.VISIBLE);

            // Restore editor state
            binding.codeEditor.setEditable(true);

            // Exit full screen mode
            WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
            controller.show(WindowInsetsCompat.Type.systemBars());
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Enable Edge-to-Edge
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);

        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(!isNight());
        controller.setAppearanceLightNavigationBars(!isNight());

        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        // Apply insets to avoid system bars overlapping UI
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, insets) -> {
            int statusBarHeight = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top;
            int navBarHeight = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
            int imeHeight = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;

            binding.toolbar.setPadding(0, statusBarHeight, 0, 0);
            binding.toolbar.getLayoutParams().height = (int) (48 * getResources().getDisplayMetrics().density) + statusBarHeight;

            // Side menu padding for status bar
            binding.sideMenu.setPadding((int)(16 * getResources().getDisplayMetrics().density),
                    statusBarHeight + (int)(8 * getResources().getDisplayMetrics().density),
                    (int)(16 * getResources().getDisplayMetrics().density),
                    (int)(16 * getResources().getDisplayMetrics().density));

            // Add padding to the bottom-most container to stay above navigation bar and keyboard
            int bottomInset = Math.max(navBarHeight, imeHeight);
            View bottomBar = binding.dotIndicator.getParent() instanceof View ? (View) binding.dotIndicator.getParent() : binding.dotIndicator;
            bottomBar.setPadding(0, 0, 0, bottomInset);

            return insets;
        });

        // Code Editor Setup
        binding.codeEditor.setEditorLanguage(new CustomJavaLanguage());
        binding.codeEditor.setColorScheme(new SchemeDarcula());
        var completionWindow = binding.codeEditor.getComponent(io.github.rosemoe.sora.widget.component.EditorAutoCompletion.class);
        completionWindow.setLayout(new CustomCompletionLayout());
        completionWindow.setAdapter(new SimpleCompletionItemAdapter());
        binding.codeEditor.setTextSize(14);
        binding.codeEditor.setTypefaceText(Typeface.MONOSPACE);
        // Customizing Colors to match the image
        binding.codeEditor.getProps().deleteMultiSpaces = -1;
        EditorColorScheme scheme = binding.codeEditor.getColorScheme();

        scheme.setColor(EditorColorScheme.WHOLE_BACKGROUND, getColor(R.color.ed_bg));
        scheme.setColor(EditorColorScheme.TEXT_NORMAL, getColor(R.color.ed_text));
        scheme.setColor(EditorColorScheme.KEYWORD, getColor(R.color.ed_keyword));
        scheme.setColor(EditorColorScheme.IDENTIFIER_NAME, getColor(R.color.ed_ident));
        scheme.setColor(EditorColorScheme.LITERAL, getColor(R.color.ed_literal));
        scheme.setColor(EditorColorScheme.COMMENT, getColor(R.color.ed_comment));
        scheme.setColor(EditorColorScheme.OPERATOR, getColor(R.color.ed_text));
        scheme.setColor(EditorColorScheme.IDENTIFIER_VAR, getColor(R.color.ed_var));
        scheme.setColor(EditorColorScheme.FUNCTION_NAME, getColor(R.color.ed_text));
        scheme.setColor(EditorColorScheme.ANNOTATION, getColor(R.color.ed_annotation));
        scheme.setColor(EditorColorScheme.COMPLETION_WND_BACKGROUND, getColor(R.color.np_surface));
        scheme.setColor(EditorColorScheme.COMPLETION_WND_CORNER, getColor(R.color.np_border));
        scheme.setColor(EditorColorScheme.LINE_NUMBER, getColor(R.color.ed_linenum));
        scheme.setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, Color.TRANSPARENT);
        scheme.setColor(EditorColorScheme.LINE_DIVIDER, Color.TRANSPARENT);
        scheme.setColor(EditorColorScheme.CURRENT_LINE, getColor(R.color.ed_curline));
        scheme.setColor(EditorColorScheme.SELECTED_TEXT_BACKGROUND, getColor(R.color.ed_select));
        scheme.setColor(EditorColorScheme.SELECTION_INSERT, getColor(R.color.ed_caret));
        scheme.setColor(EditorColorScheme.SELECTION_HANDLE, getColor(R.color.np_accent));
        applyExtraEditorColors(scheme);

        // Comprehensive fix for floating line number bubble (L14)
        try {
            for (java.lang.reflect.Field field : EditorColorScheme.class.getFields()) {
                String name = field.getName();
                if (name.contains("LINE_NUMBER_PANEL") || name.contains("LINE_NUMBER_HINT")) {
                    if (name.contains("TEXT") || name.contains("FOREGROUND")) {
                        scheme.setColor(field.getInt(null), getColor(R.color.np_text_strong));
                    } else if (name.contains("BG") || name.contains("BACKGROUND")) {
                        scheme.setColor(field.getInt(null), getColor(R.color.np_panel));
                    }
                }
            }
        } catch (Exception ignored) {}

        binding.codeEditor.setDividerWidth(0);

        float density = getResources().getDisplayMetrics().density;
        binding.codeEditor.setLineNumberMarginLeft(5 * density);
        binding.codeEditor.setDividerMargin(12 * density, 0);

        binding.codeEditor.setVerticalScrollBarEnabled(true);
        binding.codeEditor.setHorizontalScrollBarEnabled(false);

        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.RECTANGLE);
        thumb.setColor(getColor(R.color.np_scroll));
        thumb.setCornerRadius(2 * density);
        InsetDrawable thinThumb = new InsetDrawable(thumb, (int) (6 * density), 0, (int) (1 * density), 0);
        binding.codeEditor.setVerticalScrollbarThumbDrawable(thinThumb);

        setupSymbolBar();

        ExecutorService initExecutor = Executors.newSingleThreadExecutor();
        initExecutor.execute(this::extractAndroidJar);

        setupFileSystem(true);
        setupSearch();

        handleIntent(getIntent());

        applyOrientationChanges(getResources().getConfiguration().orientation);

        binding.drawerLayout.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerStateChanged(int newState) {
                if (newState != DrawerLayout.STATE_IDLE) {
                    hideKeyboard();
                }
            }

            @Override
            public void onDrawerClosed(@NonNull View drawerView) {
                if (isSelectionMode) {
                    isSelectionMode = false;
                    selectedPaths.clear();
                    updateSelectionModeUI();
                    refreshFileList();
                }
            }
        });

        binding.btnShareSelected.setOnClickListener(v -> {
            if (!isSelectionMode || selectedPaths.isEmpty()) return;
            List<File> filesToShare = new ArrayList<>();
            for (String path : selectedPaths) {
                File f = new File(path);
                if (f.exists()) filesToShare.add(f);
            }
            shareSelectedFiles(filesToShare);
        });

        binding.btnDeleteSelected.setOnClickListener(v -> {
            if (!isSelectionMode || selectedPaths.isEmpty()) return;

            int fileCount = 0;
            int folderCount = 0;
            List<File> selectedFiles = new ArrayList<>();
            for (String path : selectedPaths) {
                File f = new File(path);
                if (f.exists()) {
                    selectedFiles.add(f);
                    if (f.isDirectory()) {
                        folderCount++;
                    } else {
                        fileCount++;
                    }
                }
            }

            if (selectedFiles.isEmpty()) {
                isSelectionMode = false;
                selectedPaths.clear();
                updateSelectionModeUI();
                refreshFileList();
                return;
            }

            StringBuilder msg = new StringBuilder("Are you sure you want to delete ");
            if (fileCount > 0 && folderCount > 0) {
                msg.append(fileCount).append(" ").append(fileCount == 1 ? "file" : "files")
                        .append(" and ")
                        .append(folderCount).append(" ").append(folderCount == 1 ? "folder" : "folders");
            } else if (fileCount > 0) {
                msg.append(fileCount).append(" ").append(fileCount == 1 ? "file" : "files");
            } else if (folderCount > 0) {
                msg.append(folderCount).append(" ").append(folderCount == 1 ? "folder" : "folders");
            }
            msg.append("?");

            showConfirmDialog("Delete Selected", msg.toString(), "Delete", () -> {
                for (File f : selectedFiles) {
                    if (!f.exists()) continue;
                    String path = f.getAbsolutePath();
                    boolean success = f.isDirectory() ? deleteRecursive(f) : f.delete();
                    if (success) {
                        List<File> toRemove = new ArrayList<>();
                        for (File openF : openFiles) {
                            if (openF.getAbsolutePath().equals(path) || openF.getAbsolutePath().startsWith(path + File.separator)) {
                                toRemove.add(openF);
                            }
                        }
                        for (File openF : toRemove) {
                            int idx = openFiles.indexOf(openF);
                            fileStates.remove(openF.getAbsolutePath());
                            openFiles.remove(idx);
                            if (currentFileIndex == idx) {
                                currentFileIndex = -1;
                                binding.codeEditor.setText("");
                            } else if (currentFileIndex > idx) {
                                currentFileIndex--;
                            }
                        }

                        Set<String> toRemoveExp = new HashSet<>();
                        for (String p : expandedPaths) {
                            if (p.equals(path) || p.startsWith(path + File.separator)) {
                                toRemoveExp.add(p);
                            }
                        }
                        expandedPaths.removeAll(toRemoveExp);

                        MediaScannerConnection.scanFile(this, new String[]{path}, null, null);
                    }
                }

                selectedPaths.clear();
                isSelectionMode = false;
                updateSelectionModeUI();
                refreshFileList();
                updateTabs();
                saveEditorState();
                Toast.makeText(this, "Deleted selected items", Toast.LENGTH_SHORT).show();
            });
        });

        binding.btnMenu.setOnClickListener(v -> {
            hideKeyboard();
            binding.drawerLayout.openDrawer(GravityCompat.START);
        });
        binding.btnNewFile.setOnClickListener(v -> {
            if (!checkStoragePermission() || npFolder == null) {
                Toast.makeText(this, "Storage permission is required to create files", Toast.LENGTH_SHORT).show();
                requestStoragePermission();
            } else {
                showNewFileDialog(npFolder);
            }
        });
        binding.etFileSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String query = s.toString().trim();
                binding.btnClearFileSearch.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
                refreshFileList();
            }
        });
        binding.btnClearFileSearch.setOnClickListener(v -> binding.etFileSearch.setText(""));

        binding.btnNewFolderRoot.setOnClickListener(v -> {
            if (!checkStoragePermission() || npFolder == null) {
                Toast.makeText(this, "Storage permission is required to create folders", Toast.LENGTH_SHORT).show();
                requestStoragePermission();
            } else {
                showNewFolderDialog(npFolder);
            }
        });
        binding.btnNewFolderRoot.setImageResource(R.drawable.folder);
        binding.btnNewFolderRoot.setColorFilter(getColor(R.color.np_accent));

        binding.btnDatabase.setOnClickListener(v -> {
            binding.drawerLayout.closeDrawer(GravityCompat.START);
            startActivity(new Intent(this, DatabaseActivity.class));
        });

        binding.btnInfo.setOnClickListener(v -> showAboutDialog());
        binding.tvStorageWarning.setOnClickListener(v -> requestStoragePermission());

        binding.btnRun.setOnClickListener(v -> {
            if (currentFileIndex == -1 || currentFileIndex >= openFiles.size()) return;
            File currentFile = openFiles.get(currentFileIndex);
            if (!currentFile.getName().toLowerCase().endsWith(".java")) {
                Toast.makeText(this, "Only Java files can be executed", Toast.LENGTH_SHORT).show();
                return;
            }

            saveCurrentFile();
            String code = binding.codeEditor.getText().toString();

            if (code.trim().isEmpty()) {
                return;
            }
            if (androidJarFile == null || !androidJarFile.exists()) {
                return;
            }

            showTerminalDialog();

            ExecutorService executor = Executors.newSingleThreadExecutor();
            executor.execute(() -> compileAndRunRealJava(code));
        });
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent != null && (Intent.ACTION_VIEW.equals(intent.getAction()) || Intent.ACTION_EDIT.equals(intent.getAction()))) {
            Uri uri = intent.getData();
            if (uri != null) {
                // Try to take persistable URI permission
                try {
                    int takeFlags = 0;
                    if ((intent.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0) {
                        takeFlags |= Intent.FLAG_GRANT_READ_URI_PERMISSION;
                    }
                    if ((intent.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0) {
                        takeFlags |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                    }
                    if (takeFlags != 0) {
                        getContentResolver().takePersistableUriPermission(uri, takeFlags);
                    }
                } catch (SecurityException ignored) {
                }
                processUri(uri);
            }
        }
    }

    private void processUri(@NonNull Uri uri) {
        if (npFolder == null) {
            setupFileSystem();
        }
        if (npFolder == null) return;

        File fileToOpen = null;

        // Try to get file path if it's a file scheme
        if ("file".equals(uri.getScheme())) {
            String path = uri.getPath();
            if (path != null) {
                File file = new File(path);
                if (file.exists()) {
                    fileToOpen = file;
                }
            }
        }

        if (fileToOpen == null) {
            // It's a content URI (like WhatsApp) or file path didn't work
            String fileName = "external_file.java";
            try (android.database.Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                    if (nameIndex != -1) {
                        fileName = cursor.getString(nameIndex);
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }

            try {
                // Use cache directory instead of NPjava folder for external files
                File cacheDir = new File(getExternalCacheDir(), "external_cache");
                if (!cacheDir.exists()) cacheDir.mkdirs();

                fileToOpen = new File(cacheDir, fileName);
                try (InputStream is = getContentResolver().openInputStream(uri);
                     FileOutputStream fos = new FileOutputStream(fileToOpen)) {
                    byte[] buffer = new byte[1024];
                    int len;
                    while ((len = is.read(buffer)) > 0) {
                        fos.write(buffer, 0, len);
                    }
                }
                // Store URI mapping for saving later
                externalFileUris.put(fileToOpen.getAbsolutePath(), uri.toString());
            } catch (Exception e) {
                Toast.makeText(this, "Failed to open external file: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                return;
            }
        }

        if (fileToOpen != null) {
            // Check if it's already in openFiles
            for (int i = 0; i < openFiles.size(); i++) {
                if (openFiles.get(i).getAbsolutePath().equals(fileToOpen.getAbsolutePath())) {
                    switchToFile(i);
                    return;
                }
            }

            // Add as a new tab
            openFiles.add(fileToOpen);
            switchToFile(openFiles.size() - 1);

            // If it's not in the main folder, show a small hint that it's temporary
            if (!fileToOpen.getAbsolutePath().startsWith(npFolder.getAbsolutePath())) {
                Toast.makeText(this, "Opening external file (Temporary)", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Check permission again when returning from settings
        setupFileSystem();
        DbPaths.init(this); // permission may have changed: keep the JDBC driver and Database Manager in sync
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Automatically save when app goes to background or is closed
        saveCurrentFile();
        saveEditorState();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 100) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                // Permission granted, setup file system
                setupFileSystem(false);
            } else {
                Toast.makeText(this, "Storage permission is required to read/write files.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void hideKeyboard() {
        View view = this.getCurrentFocus();
        if (view != null) {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
            }
        }
    }

    private void setupSearch() {
        binding.codeEditor.subscribeEvent(PublishSearchResultEvent.class, (event, unsubscribe) -> {
            refreshSearchCount();
        });

        binding.btnMore.setOnClickListener(v -> {
            showMoreMenu(v);
        });

        binding.btnCloseSearch.setOnClickListener(v -> {
            closeSearch();
        });

        binding.etFind.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String text = s.toString();
                if (!text.isEmpty()) {
                    binding.codeEditor.getSearcher().search(text, new EditorSearcher.SearchOptions(EditorSearcher.SearchOptions.TYPE_NORMAL, true));
                } else {
                    binding.codeEditor.getSearcher().stopSearch();
                }
            }
        });

        binding.btnFindNext.setOnClickListener(v -> {
            if (binding.codeEditor.getSearcher().hasQuery()) {
                binding.codeEditor.getSearcher().gotoNext();
                refreshSearchCount();
            }
        });
        binding.btnFindPrev.setOnClickListener(v -> {
            if (binding.codeEditor.getSearcher().hasQuery()) {
                binding.codeEditor.getSearcher().gotoPrevious();
                refreshSearchCount();
            }
        });

        binding.btnReplace.setOnClickListener(v -> {
            if (binding.codeEditor.getSearcher().hasQuery()) {
                binding.codeEditor.getSearcher().replaceCurrentMatch(binding.etReplace.getText().toString());
                refreshSearchCount();
            }
        });

        binding.btnReplaceAll.setOnClickListener(v -> {
            if (!binding.codeEditor.getSearcher().hasQuery()) {
                Toast.makeText(this, "Please enter text to find", Toast.LENGTH_SHORT).show();
                return;
            }
            customReplaceAll(binding.etReplace.getText().toString());
            refreshSearchCount();
        });
    }

    private void openSearch() {
        binding.searchLayout.setVisibility(View.VISIBLE);
        binding.etFind.requestFocus();

        binding.toolbar.setVisibility(View.GONE);
        binding.tabBar.setVisibility(View.GONE);
    }

    private void closeSearch() {
        binding.searchLayout.setVisibility(View.GONE);
        binding.codeEditor.getSearcher().stopSearch();
        binding.tvSearchCount.setText("0/0");

        binding.toolbar.setVisibility(View.VISIBLE);
        binding.tabBar.setVisibility(View.VISIBLE);
    }

    private android.graphics.drawable.Drawable getMenuItemBackground(int position, int count, float radiusPx) {
        float[] radii;
        if (count == 1) {
            radii = new float[]{radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx};
        } else if (position == 0) {
            radii = new float[]{radiusPx, radiusPx, radiusPx, radiusPx, 0, 0, 0, 0};
        } else if (position == count - 1) {
            radii = new float[]{0, 0, 0, 0, radiusPx, radiusPx, radiusPx, radiusPx};
        } else {
            radii = new float[]{0, 0, 0, 0, 0, 0, 0, 0};
        }

        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setCornerRadii(radii);
        mask.setColor(Color.WHITE);

        GradientDrawable content = new GradientDrawable();
        content.setShape(GradientDrawable.RECTANGLE);
        content.setCornerRadii(radii);
        content.setColor(Color.TRANSPARENT);

        android.content.res.ColorStateList rippleColor = android.content.res.ColorStateList.valueOf(getColor(R.color.np_accent_soft));
        return new android.graphics.drawable.RippleDrawable(rippleColor, content, mask);
    }

    private void showMoreMenu(View view) {
        ListPopupWindow popup = new ListPopupWindow(this);
        popup.setListSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        List<MenuOption> items = Arrays.asList(
                new MenuOption("Search", R.drawable.ic_search),
                new MenuOption("Format Code", R.drawable.format),
                new MenuOption(isNight() ? "Light Mode" : "Dark Mode", isNight() ? R.drawable.ic_light_mode : R.drawable.ic_dark_mode)
        );

        float density = getResources().getDisplayMetrics().density;
        float radiusPx = 20 * density;

        popup.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public Object getItem(int position) { return items.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                if (convertView == null) {
                    convertView = LayoutInflater.from(MainActivity.this).inflate(R.layout.item_menu_option, parent, false);
                }
                MenuOption item = items.get(position);
                ImageView icon = convertView.findViewById(R.id.menuIcon);
                TextView title = convertView.findViewById(R.id.menuTitle);
                icon.setImageResource(item.iconRes);
                title.setText(item.title);

                convertView.setBackground(getMenuItemBackground(position, items.size(), radiusPx));

                final int pos = position;
                final int total = items.size();
                convertView.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override
                    public void getOutline(View v, android.graphics.Outline outline) {
                        int w = v.getWidth();
                        int h = v.getHeight();
                        if (w <= 0 || h <= 0) return;
                        if (total == 1) {
                            outline.setRoundRect(0, 0, w, h, radiusPx);
                        } else if (pos == 0) {
                            outline.setRoundRect(0, 0, w, h + (int) radiusPx, radiusPx);
                        } else if (pos == total - 1) {
                            outline.setRoundRect(0, -(int) radiusPx, w, h, radiusPx);
                        } else {
                            outline.setRect(0, 0, w, h);
                        }
                    }
                });
                convertView.setClipToOutline(true);

                return convertView;
            }
        });

        popup.setAnchorView(view);
        popup.setWidth((int) (180 * density));
        popup.setHeight(ListPopupWindow.WRAP_CONTENT);
        popup.setModal(true);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.np_surface));
        bg.setCornerRadius(radiusPx);
        bg.setStroke((int) (1 * density), getColor(R.color.np_border));
        popup.setBackgroundDrawable(bg);

        popup.setOnItemClickListener((parent, v, position, id) -> {
            if (position == 0) {
                if (binding.searchLayout.getVisibility() == View.VISIBLE) {
                    closeSearch();
                } else {
                    openSearch();
                }
            } else if (position == 1) {
                formatCode();
            } else if (position == 2) {
                popup.dismiss();
                toggleTheme();
                return;
            }
            popup.dismiss();
        });

        popup.show();
    }

    private boolean isNight() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private void toggleTheme() {
        saveCurrentFile();
        saveEditorState();
        boolean toDark = !isNight();
        getSharedPreferences(NpApplication.PREFS, MODE_PRIVATE).edit().putBoolean(NpApplication.KEY_DARK, toDark).apply();
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(toDark
                ? androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
                : androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO);
    }

    private void setSchemeColor(EditorColorScheme scheme, String fieldName, int color) {
        try {
            scheme.setColor(EditorColorScheme.class.getField(fieldName).getInt(null), color);
        } catch (Throwable ignored) {}
    }

    private void applyExtraEditorColors(EditorColorScheme scheme) {
        setSchemeColor(scheme, "COMPLETION_WND_TEXT_PRIMARY", getColor(R.color.np_text_strong));
        setSchemeColor(scheme, "COMPLETION_WND_TEXT_SECONDARY", getColor(R.color.np_muted));
        setSchemeColor(scheme, "COMPLETION_WND_ITEM_CURRENT", getColor(R.color.np_accent_soft));
        setSchemeColor(scheme, "MATCHED_TEXT_BACKGROUND", getColor(R.color.np_accent_soft));
        setSchemeColor(scheme, "BLOCK_LINE", getColor(R.color.np_border));
        setSchemeColor(scheme, "BLOCK_LINE_CURRENT", getColor(R.color.np_muted));
        setSchemeColor(scheme, "NON_PRINTABLE_CHAR", getColor(R.color.np_muted));
        setSchemeColor(scheme, "TEXT_SELECTED", getColor(R.color.ed_text));
        setSchemeColor(scheme, "SELECTION_HANDLE", getColor(R.color.np_accent));
        setSchemeColor(scheme, "HIGHLIGHTED_DELIMITERS_FOREGROUND", getColor(R.color.np_accent));
        setSchemeColor(scheme, "SCROLL_BAR_THUMB", getColor(R.color.np_scroll));
        setSchemeColor(scheme, "SCROLL_BAR_THUMB_PRESSED", getColor(R.color.np_muted));
    }

    private void formatCode() {
        String content = binding.codeEditor.getText().toString();
        if (content.trim().isEmpty()) return;

        StringBuilder formatted = new StringBuilder();
        String[] lines = content.split("\n");
        int indentLevel = 0;
        String indent = "    ";
        boolean lastWasEmpty = false;

        for (String line : lines) {
            String trimmed = line.trim();

            if (trimmed.isEmpty()) {
                if (!lastWasEmpty && formatted.length() > 0) {
                    formatted.append("\n");
                    lastWasEmpty = true;
                }
                continue;
            }
            lastWasEmpty = false;

            if (trimmed.startsWith("}")) {
                indentLevel--;
            }
            if (indentLevel < 0) indentLevel = 0;

            for (int i = 0; i < indentLevel; i++) {
                formatted.append(indent);
            }

            // Basic spacing cleanup around braces
            String cleanLine = trimmed
                    .replaceAll("\\s*\\{\\s*", " {")
                    .replaceAll("\\s*\\}\\s*", "} ")
                    .replace("}  else", "} else")
                    .replace("else  {", "else {")
                    .trim();

            formatted.append(cleanLine).append("\n");

            if (trimmed.endsWith("{")) {
                indentLevel++;
            }
        }

        replaceWholeTextUndoable(formatted.toString());
        Toast.makeText(this, "Code formatted", Toast.LENGTH_SHORT).show();
    }

    private void customReplaceAll(String replacement) {
        EditorSearcher searcher = binding.codeEditor.getSearcher();
        if (!searcher.hasQuery()) return;

        try {
            searcher.replaceAll(replacement);
            Toast.makeText(this, "All occurrences replaced", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            // Fallback agar replaceAll mein koi issue ho
            Content content = binding.codeEditor.getText();
            String pattern = binding.etFind.getText().toString();
            String oldText = content.toString();
            String newText = oldText.replace(pattern, replacement);
            if (!oldText.equals(newText)) {
                replaceWholeTextUndoable(newText);
            }
        }
    }

    private void refreshSearchCount() {
        EditorSearcher searcher = binding.codeEditor.getSearcher();
        if (searcher.hasQuery()) {
            int count = searcher.getMatchedPositionCount();
            int index = searcher.getCurrentMatchedPositionIndex();
            mainHandler_ui.post(() -> {
                if (count > 0) {
                    binding.tvSearchCount.setText((index != -1 ? (index + 1) : 0) + "/" + count);
                } else {
                    binding.tvSearchCount.setText("0/0");
                }
            });
        } else {
            mainHandler_ui.post(() -> binding.tvSearchCount.setText("0/0"));
        }
    }

    private void setupSymbolBar() {
        binding.symbolViewPager.setAdapter(new RecyclerView.Adapter<SymbolViewHolder>() {
            @NonNull @Override public SymbolViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_symbol_bar_page, parent, false);
                return new SymbolViewHolder(view);
            }
            @Override public void onBindViewHolder(@NonNull SymbolViewHolder holder, int position) {
                holder.container.removeAllViews();
                if (position == 0) {
                    addSymbolButton(holder.container, "Tab", v -> binding.codeEditor.indentOrCommitTab());
                    addIconButton(holder.container, R.drawable.ic_undo, v -> binding.codeEditor.undo());
                    addIconButton(holder.container, R.drawable.ic_redo, v -> binding.codeEditor.redo());

                    ImageButton left = addIconButton(holder.container, R.drawable.ic_arrow_left, null);
                    setRepeatableAction(left, () -> binding.codeEditor.moveOrExtendSelection(SelectionMovement.LEFT, false));

                    ImageButton up = addIconButton(holder.container, R.drawable.ic_arrow_up, null);
                    setRepeatableAction(up, () -> binding.codeEditor.moveOrExtendSelection(SelectionMovement.UP, false));

                    ImageButton down = addIconButton(holder.container, R.drawable.ic_arrow_down, null);
                    setRepeatableAction(down, () -> binding.codeEditor.moveOrExtendSelection(SelectionMovement.DOWN, false));

                    ImageButton right = addIconButton(holder.container, R.drawable.ic_arrow_right, null);
                    setRepeatableAction(right, () -> binding.codeEditor.moveOrExtendSelection(SelectionMovement.RIGHT, false));
                } else {
                    addSymbolButton(holder.container, "\" \"", v -> binding.codeEditor.insertText("\"\"", 1));
                    addSymbolButton(holder.container, "( )", v -> binding.codeEditor.insertText("()", 1));
                    addSymbolButton(holder.container, "{ }", v -> binding.codeEditor.insertText("{}", 1));
                    addSymbolButton(holder.container, "[ ]", v -> binding.codeEditor.insertText("[]", 1));
                    addSymbolButton(holder.container, "=", v -> binding.codeEditor.insertText("=", 1));
                    addSymbolButton(holder.container, ";", v -> binding.codeEditor.insertText(";", 1));
                }
            }
            @Override public int getItemCount() { return 2; }
        });

        binding.symbolViewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageSelected(int position) {
                binding.dot1.setImageResource(position == 0 ? R.drawable.dot_active : R.drawable.dot_inactive);
                binding.dot2.setImageResource(position == 1 ? R.drawable.dot_active : R.drawable.dot_inactive);
            }
        });
    }

    private void addSymbolButton(ViewGroup parent, String text, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(getColor(R.color.np_muted));
        tv.setTextSize(14);
        tv.setGravity(android.view.Gravity.CENTER);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f));
        tv.setBackgroundColor(Color.TRANSPARENT);
        tv.setOnClickListener(listener);
        tv.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                v.setScaleX(0.5f);
                v.setScaleY(0.5f);
                v.setAlpha(0.5f);
            } else if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) {
                v.setScaleX(1.0f);
                v.setScaleY(1.0f);
                v.setAlpha(1.0f);
            }
            return false;
        });
        parent.addView(tv);
    }

    private ImageButton addIconButton(ViewGroup parent, int resId, View.OnClickListener listener) {
        ImageButton btn = new ImageButton(this);
        btn.setImageResource(resId);
        btn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btn.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f));
        btn.setBackgroundColor(Color.TRANSPARENT);
        if (listener != null) btn.setOnClickListener(listener);
        btn.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        v.setScaleX(0.7f);
                        v.setScaleY(0.7f);
                        v.setAlpha(0.6f);
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float diffX = Math.abs(event.getRawX() - downX);
                        float diffY = Math.abs(event.getRawY() - downY);
                        if (diffX > 10 || diffY > 10) {
                            v.setScaleX(1.0f);
                            v.setScaleY(1.0f);
                            v.setAlpha(1.0f);
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.setScaleX(1.0f);
                        v.setScaleY(1.0f);
                        v.setAlpha(1.0f);
                        break;
                }
                return false;
            }
        });
        parent.addView(btn);
        return btn;
    }

    private static class SymbolViewHolder extends RecyclerView.ViewHolder {
        LinearLayout container;
        SymbolViewHolder(View v) {
            super(v);
            container = (LinearLayout) v.findViewById(R.id.container);
        }
    }

    private void setRepeatableAction(View view, Runnable action) {
        view.setOnTouchListener(new View.OnTouchListener() {
            private Handler handler;
            private boolean isTriggered = false;
            private float downX, downY;
            private final int touchSlop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();

            private final Runnable repeatRunnable = new Runnable() {
                @Override
                public void run() {
                    action.run();
                    if (handler != null) handler.postDelayed(this, 50);
                }
            };

            private final Runnable initialRunnable = new Runnable() {
                @Override
                public void run() {
                    action.run();
                    isTriggered = true;
                    if (handler != null) handler.postDelayed(repeatRunnable, 500);
                }
            };

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        isTriggered = false;
                        v.setScaleX(0.7f);
                        v.setScaleY(0.7f);
                        v.setAlpha(0.6f);
                        handler = new Handler(Looper.getMainLooper());
                        handler.postDelayed(initialRunnable, 100);
                        v.setPressed(true);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float diffX = Math.abs(event.getRawX() - downX);
                        float diffY = Math.abs(event.getRawY() - downY);
                        if (diffX > touchSlop || diffY > touchSlop) {
                            cleanup(v);
                        }
                        return false;
                    case MotionEvent.ACTION_UP:
                        if (!isTriggered && handler != null) {
                            action.run();
                        }
                        cleanup(v);
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        cleanup(v);
                        return true;
                }
                return false;
            }

            private void cleanup(View v) {
                v.setScaleX(1.0f);
                v.setScaleY(1.0f);
                v.setAlpha(1.0f);
                if (handler != null) {
                    handler.removeCallbacks(initialRunnable);
                    handler.removeCallbacks(repeatRunnable);
                    handler = null;
                }
                v.setPressed(false);
            }
        });
    }

    private void showAboutDialog() {
        boolean hasPermission = checkStoragePermission();

        View view = LayoutInflater.from(this).inflate(R.layout.dialog_about, null);
        TextView tvWarning = view.findViewById(R.id.tvAboutPermissionWarning);
        View btnSettings = view.findViewById(R.id.btnSettings);
        View btnOk = view.findViewById(R.id.btnOk);

        if (!hasPermission) {
            tvWarning.setVisibility(View.VISIBLE);
            btnSettings.setVisibility(View.VISIBLE);
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(view)
                .create();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }

        btnSettings.setOnClickListener(v -> {
            requestStoragePermission();
            dialog.dismiss();
        });
        btnOk.setOnClickListener(v -> dialog.dismiss());

        dialog.show();
    }

    private void openStorageSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } catch (Exception e) {
                Intent intent = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                startActivity(intent);
            }
        } else {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        }
    }

    private boolean permissionRequestedOnLaunch = false;

    private boolean checkStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        } else {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        }
    }

    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            openStorageSettings();
        } else {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    100);
        }
    }

    private void setupFileSystem() {
        setupFileSystem(false);
    }

    private void setupFileSystem(boolean requestIfMissing) {
        boolean hasPermission = checkStoragePermission();

        if (!hasPermission && requestIfMissing && !permissionRequestedOnLaunch) {
            permissionRequestedOnLaunch = true;
            requestStoragePermission();
        }

        if (hasPermission) {
            binding.tvStorageWarning.setVisibility(View.GONE);
            npFolder = new File(Environment.getExternalStorageDirectory(), "NPjava");
            if (!npFolder.exists()) npFolder.mkdirs();

            binding.rvFiles.setLayoutManager(new LinearLayoutManager(this));
            refreshFileList();

            if (openFiles.isEmpty()) {
                loadEditorState();
            }

            File[] files = npFolder.listFiles((dir, name) -> name.endsWith(".java"));
            if (files != null && files.length > 0) {
                if (currentFileIndex == -1) openFile(files[0]);
            }
        } else {
            binding.tvStorageWarning.setVisibility(View.VISIBLE);
        }
    }

    private void closeFileSearch() {
        binding.etFileSearch.setText("");
        hideKeyboard();
        refreshFileList();
    }

    private void updateSelectionModeUI() {
        binding.btnNewFolderRoot.setVisibility(isSelectionMode ? View.GONE : View.VISIBLE);
        binding.btnInfo.setVisibility(isSelectionMode ? View.GONE : View.VISIBLE);
        binding.btnDatabase.setVisibility(isSelectionMode ? View.GONE : View.VISIBLE);
        binding.btnShareSelected.setVisibility(isSelectionMode ? View.VISIBLE : View.GONE);
        binding.btnDeleteSelected.setVisibility(isSelectionMode ? View.VISIBLE : View.GONE);
    }

    private void animateCheckbox(ImageView ivSelect, boolean select) {
        if (ivSelect == null) return;
        ivSelect.animate().cancel();
        if (select) {
            ivSelect.setImageResource(R.drawable.ic_checkbox_selected);
            ivSelect.setScaleX(0.2f);
            ivSelect.setScaleY(0.2f);
            ivSelect.setAlpha(0.2f);
            ivSelect.animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .alpha(1.0f)
                    .setDuration(220)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(2.2f))
                    .start();
        } else {
            ivSelect.animate()
                    .scaleX(0.2f)
                    .scaleY(0.2f)
                    .alpha(0.2f)
                    .setDuration(120)
                    .withEndAction(() -> {
                        ivSelect.setImageResource(R.drawable.ic_checkbox_unselected);
                        ivSelect.setScaleX(1.0f);
                        ivSelect.setScaleY(1.0f);
                        ivSelect.setAlpha(1.0f);
                    })
                    .start();
        }
    }

    private void toggleSelection(File file, ImageView ivSelect) {
        String path = file.getAbsolutePath();
        boolean nowSelected;
        if (selectedPaths.contains(path)) {
            selectedPaths.remove(path);
            nowSelected = false;
        } else {
            selectedPaths.add(path);
            nowSelected = true;
        }

        if (ivSelect != null) {
            animateCheckbox(ivSelect, nowSelected);
        }

        if (selectedPaths.isEmpty()) {
            isSelectionMode = false;
            updateSelectionModeUI();
            if (binding.rvFiles.getAdapter() != null) {
                binding.rvFiles.getAdapter().notifyDataSetChanged();
            }
        }
    }

    private void shareSelectedFiles(List<File> selectedItems) {
        if (selectedItems == null || selectedItems.isEmpty()) return;

        if (selectedItems.size() == 1) {
            shareFileOrFolder(selectedItems.get(0));
            return;
        }

        boolean hasFolder = false;
        for (File f : selectedItems) {
            if (f.isDirectory()) {
                hasFolder = true;
                break;
            }
        }

        if (!hasFolder) {
            try {
                ArrayList<Uri> uris = new ArrayList<>();
                for (File file : selectedItems) {
                    if (file.exists() && file.isFile()) {
                        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".provider", file);
                        uris.add(uri);
                    }
                }
                if (uris.isEmpty()) return;

                Intent shareIntent = new Intent(Intent.ACTION_SEND_MULTIPLE);
                shareIntent.setType("*/*");
                shareIntent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(shareIntent, "Share files"));
            } catch (Exception e) {
                e.printStackTrace();
                Toast.makeText(this, "Failed to share files: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        } else {
            Toast.makeText(this, "Preparing items for sharing...", Toast.LENGTH_SHORT).show();
            Executors.newSingleThreadExecutor().execute(() -> {
                try {
                    File cacheDir = getExternalCacheDir();
                    if (cacheDir == null) cacheDir = getCacheDir();
                    File shareDir = new File(cacheDir, "shared_zips");
                    if (!shareDir.exists()) shareDir.mkdirs();

                    ArrayList<Uri> uris = new ArrayList<>();
                    for (File item : selectedItems) {
                        if (!item.exists()) continue;
                        if (item.isDirectory()) {
                            File zipFile = new File(shareDir, item.getName() + ".zip");
                            if (zipFile.exists()) zipFile.delete();
                            zipFolder(item, zipFile);
                            Uri uri = FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".provider", zipFile);
                            uris.add(uri);
                        } else {
                            Uri uri = FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".provider", item);
                            uris.add(uri);
                        }
                    }

                    if (uris.isEmpty()) return;

                    mainHandler_ui.post(() -> {
                        try {
                            Intent shareIntent = new Intent(Intent.ACTION_SEND_MULTIPLE);
                            shareIntent.setType("*/*");
                            shareIntent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                            shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(Intent.createChooser(shareIntent, "Share selected items"));
                        } catch (Exception e) {
                            e.printStackTrace();
                            Toast.makeText(MainActivity.this, "Failed to share: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    });
                } catch (Exception e) {
                    e.printStackTrace();
                    mainHandler_ui.post(() -> Toast.makeText(MainActivity.this, "Failed to prepare items: " + e.getMessage(), Toast.LENGTH_SHORT).show());
                }
            });
        }
    }

    private void refreshFileList() {
        updateSelectionModeUI();
        fileItems.clear();
        if (npFolder != null && npFolder.exists()) {
            String searchQuery = binding.etFileSearch.getText().toString().trim().toLowerCase();
            if (!searchQuery.isEmpty()) {
                addSearchResultsToList(npFolder, searchQuery);
                if (fileItems.isEmpty()) {
                    binding.tvNoResults.setVisibility(View.VISIBLE);
                    binding.rvFiles.setVisibility(View.GONE);
                } else {
                    binding.tvNoResults.setVisibility(View.GONE);
                    binding.rvFiles.setVisibility(View.VISIBLE);
                }
            } else {
                binding.tvNoResults.setVisibility(View.GONE);
                binding.rvFiles.setVisibility(View.VISIBLE);
                addFilesToList(npFolder, 0);
            }
        } else {
            binding.tvNoResults.setVisibility(View.GONE);
            binding.rvFiles.setVisibility(View.VISIBLE);
        }
        binding.rvFiles.setAdapter(new FileAdapter(fileItems));
    }

    private void addSearchResultsToList(File dir, String query) {
        File[] files = dir.listFiles();
        if (files == null) return;

        Arrays.sort(files, (a, b) -> {
            if (a.isDirectory() && !b.isDirectory()) return -1;
            if (!a.isDirectory() && b.isDirectory()) return 1;
            return Long.compare(b.lastModified(), a.lastModified());
        });

        for (File file : files) {
            if (file.isFile() && file.getName().toLowerCase().endsWith(".class")) {
                continue;
            }
            if (file.getName().toLowerCase().contains(query)) {
                fileItems.add(new FileItem(file, 0, false));
            }
            if (file.isDirectory()) {
                addSearchResultsToList(file, query);
            }
        }
    }

    private void addFilesToList(File dir, int depth) {
        File[] files = dir.listFiles();
        if (files == null) return;

        Arrays.sort(files, (a, b) -> {
            if (a.isDirectory() && !b.isDirectory()) return -1;
            if (!a.isDirectory() && b.isDirectory()) return 1;
            return Long.compare(b.lastModified(), a.lastModified());
        });

        for (File file : files) {
            boolean isExpanded = expandedPaths.contains(file.getAbsolutePath());
            fileItems.add(new FileItem(file, depth, isExpanded));
            if (file.isDirectory() && isExpanded) {
                addFilesToList(file, depth + 1);
            }
        }
    }

    private class FileAdapter extends RecyclerView.Adapter<FileAdapter.ViewHolder> {
        List<FileItem> items;
        FileAdapter(List<FileItem> items) { this.items = items; }
        @NonNull @Override public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_file, parent, false);
            return new ViewHolder(view);
        }
        @Override public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            FileItem item = items.get(position);
            File file = item.file;

            boolean isSearching = !binding.etFileSearch.getText().toString().trim().isEmpty();
            String displayName = file.getName();
            if (isSearching && npFolder != null && file.getAbsolutePath().startsWith(npFolder.getAbsolutePath())) {
                String relPath = file.getAbsolutePath().substring(npFolder.getAbsolutePath().length());
                if (relPath.startsWith(File.separator)) {
                    relPath = relPath.substring(1);
                }
                if (relPath.endsWith(".java")) {
                    relPath = relPath.substring(0, relPath.length() - 5);
                }
                displayName = relPath;
            } else if (displayName.endsWith(".java")) {
                displayName = displayName.substring(0, displayName.length() - 5);
            }
            holder.tvName.setText(displayName);

            boolean isOpen = false;
            for (File openFile : openFiles) {
                if (openFile.getAbsolutePath().equals(file.getAbsolutePath())) {
                    isOpen = true;
                    break;
                }
            }
            holder.tvName.setTextColor(isOpen ? getColor(R.color.np_accent) : getColor(R.color.np_text));

            int indent = isSearching ? 0 : (int) (item.depth * 12 * getResources().getDisplayMetrics().density);
            holder.vIndent.getLayoutParams().width = indent;
            holder.vIndent.requestLayout();

            if (item.isDirectory) {
                holder.ivIcon.setImageResource(R.drawable.folder);
                holder.ivIcon.setColorFilter(getColor(R.color.np_accent));
                if (isSearching) {
                    holder.ivArrow.setVisibility(View.GONE);
                } else {
                    holder.ivArrow.setVisibility(View.VISIBLE);
                    holder.ivArrow.setImageResource(item.isExpanded ? R.drawable.ic_arrow_down : R.drawable.ic_arrow_right);
                }
            } else {
                String nameLower = file.getName().toLowerCase();
                if (nameLower.endsWith(".java")) {
                    holder.ivIcon.setImageResource(R.drawable.java);
                    holder.ivIcon.setColorFilter(null);
                    holder.ivIcon.setImageTintList(null);
                } else if (nameLower.endsWith(".txt")) {
                    holder.ivIcon.setImageResource(R.drawable.ic_txt);
                    holder.ivIcon.setColorFilter(null);
                    holder.ivIcon.setImageTintList(null);
                } else if (DbPaths.isDatabaseFileName(nameLower)) {
                    holder.ivIcon.setImageResource(R.drawable.ic_database);
                    holder.ivIcon.setColorFilter(getColor(R.color.np_accent));
                    holder.ivIcon.setImageTintList(null);
                } else if (nameLower.endsWith(".class")) {
                    holder.ivIcon.setImageResource(R.drawable.ic_file);
                    holder.ivIcon.setColorFilter(getColor(R.color.np_accent));
                    holder.ivIcon.setImageTintList(null);
                } else {
                    holder.ivIcon.setImageResource(R.drawable.ic_file);
                    holder.ivIcon.setColorFilter(getColor(R.color.np_text));
                    holder.ivIcon.setImageTintList(null);
                }
                holder.ivArrow.setVisibility(View.INVISIBLE);
            }

            boolean isSelected = selectedPaths.contains(file.getAbsolutePath());
            if (isSelectionMode) {
                holder.btnMore.setVisibility(View.GONE);
                holder.ivSelect.setVisibility(View.VISIBLE);
                holder.ivSelect.setImageResource(isSelected ? R.drawable.ic_checkbox_selected : R.drawable.ic_checkbox_unselected);
                holder.ivSelect.setScaleX(1.0f);
                holder.ivSelect.setScaleY(1.0f);
                holder.ivSelect.setAlpha(1.0f);
            } else {
                holder.btnMore.setVisibility(View.VISIBLE);
                holder.ivSelect.setVisibility(View.GONE);
            }

            holder.itemView.setOnClickListener(v -> {
                if (isSelectionMode) {
                    toggleSelection(file, holder.ivSelect);
                } else {
                    if (item.isDirectory) {
                        if (isSearching) {
                            expandedPaths.add(file.getAbsolutePath());
                            closeFileSearch();
                        } else {
                            if (expandedPaths.contains(file.getAbsolutePath())) {
                                expandedPaths.remove(file.getAbsolutePath());
                            } else {
                                expandedPaths.add(file.getAbsolutePath());
                            }
                            refreshFileList();
                        }
                    } else {
                        openFile(file);
                        binding.drawerLayout.closeDrawer(GravityCompat.START);
                    }
                }
            });

            holder.itemView.setOnLongClickListener(v -> {
                if (!isSelectionMode) {
                    isSelectionMode = true;
                    selectedPaths.clear();
                    selectedPaths.add(file.getAbsolutePath());
                    updateSelectionModeUI();
                    refreshFileList();
                } else {
                    toggleSelection(file, holder.ivSelect);
                }
                return true;
            });

            holder.ivSelect.setOnClickListener(v -> {
                if (isSelectionMode) {
                    toggleSelection(file, holder.ivSelect);
                }
            });

            holder.btnMore.setOnClickListener(v -> {
                showFileMenu(v, file);
            });
        }
        @Override public int getItemCount() { return items.size(); }
        class ViewHolder extends RecyclerView.ViewHolder {
            TextView tvName;
            ImageButton btnMore;
            ImageView ivSelect;
            ImageView ivIcon, ivArrow;
            View vIndent;
            ViewHolder(View v) {
                super(v);
                tvName = v.findViewById(R.id.tvFileName);
                btnMore = v.findViewById(R.id.btnMore);
                ivSelect = v.findViewById(R.id.ivSelect);
                ivIcon = v.findViewById(R.id.ivFileIcon);
                ivArrow = v.findViewById(R.id.ivArrow);
                vIndent = v.findViewById(R.id.vIndent);
            }
        }
    }

    private void showFileMenu(View anchor, File file) {
        ListPopupWindow popup = new ListPopupWindow(this);
        popup.setListSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        List<MenuOption> itemsList = new ArrayList<>();

        if (file.isDirectory()) {
            itemsList.add(new MenuOption("New File", R.drawable.ic_add));
            itemsList.add(new MenuOption("New Folder", R.drawable.ic_folder));
        }
        itemsList.add(new MenuOption("Rename", R.drawable.ic_edit));
        itemsList.add(new MenuOption("Share", R.drawable.ic_share));
        itemsList.add(new MenuOption("Delete", R.drawable.ic_delete));

        float density = getResources().getDisplayMetrics().density;
        float radiusPx = 20 * density;

        popup.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return itemsList.size(); }
            @Override public Object getItem(int position) { return itemsList.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                if (convertView == null) {
                    convertView = LayoutInflater.from(MainActivity.this).inflate(R.layout.item_menu_option, parent, false);
                }
                MenuOption item = itemsList.get(position);
                ImageView icon = convertView.findViewById(R.id.menuIcon);
                TextView title = convertView.findViewById(R.id.menuTitle);
                if ("New Folder".equals(item.title)) {
                    icon.setImageResource(R.drawable.folder);
                    icon.setColorFilter(getColor(R.color.np_accent));
                } else {
                    icon.setImageResource(item.iconRes);
                    icon.clearColorFilter();
                }
                title.setText(item.title);

                convertView.setBackground(getMenuItemBackground(position, itemsList.size(), radiusPx));

                final int pos = position;
                final int total = itemsList.size();
                convertView.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override
                    public void getOutline(View v, android.graphics.Outline outline) {
                        int w = v.getWidth();
                        int h = v.getHeight();
                        if (w <= 0 || h <= 0) return;
                        if (total == 1) {
                            outline.setRoundRect(0, 0, w, h, radiusPx);
                        } else if (pos == 0) {
                            outline.setRoundRect(0, 0, w, h + (int) radiusPx, radiusPx);
                        } else if (pos == total - 1) {
                            outline.setRoundRect(0, -(int) radiusPx, w, h, radiusPx);
                        } else {
                            outline.setRect(0, 0, w, h);
                        }
                    }
                });
                convertView.setClipToOutline(true);

                return convertView;
            }
        });

        popup.setAnchorView(anchor);
        popup.setWidth((int) (180 * density));
        popup.setHeight(ListPopupWindow.WRAP_CONTENT);
        popup.setModal(true);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.np_surface));
        bg.setCornerRadius(radiusPx);
        bg.setStroke((int) (1 * density), getColor(R.color.np_border));
        popup.setBackgroundDrawable(bg);

        popup.setOnItemClickListener((parent, view, position, id) -> {
            MenuOption item = itemsList.get(position);
            if ("Rename".equals(item.title)) {
                renameFile(file);
            } else if ("Share".equals(item.title)) {
                shareFileOrFolder(file);
            } else if ("Delete".equals(item.title)) {
                deleteFile(file);
            } else if ("New File".equals(item.title)) {
                showNewFileDialog(file);
            } else if ("New Folder".equals(item.title)) {
                showNewFolderDialog(file);
            }
            popup.dismiss();
        });

        popup.show();
    }

    private void shareFileOrFolder(File file) {
        if (file == null || !file.exists()) {
            Toast.makeText(this, "File or folder does not exist", Toast.LENGTH_SHORT).show();
            return;
        }
        if (file.isDirectory()) {
            shareFolder(file);
        } else {
            shareFile(file);
        }
    }

    private void shareFile(File file) {
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".provider", file);
            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            String mimeType = "*/*";
            String nameLower = file.getName().toLowerCase();
            if (nameLower.endsWith(".java")) {
                mimeType = "text/x-java";
            } else if (nameLower.endsWith(".txt")) {
                mimeType = "text/plain";
            } else if (nameLower.endsWith(".zip")) {
                mimeType = "application/zip";
            }
            shareIntent.setType(mimeType);
            shareIntent.putExtra(Intent.EXTRA_STREAM, uri);
            shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(shareIntent, "Share " + file.getName()));
        } catch (Exception e) {
            e.printStackTrace();
            Toast.makeText(this, "Failed to share: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void shareFolder(File folder) {
        Toast.makeText(this, "Compressing folder into zip...", Toast.LENGTH_SHORT).show();
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                File cacheDir = getExternalCacheDir();
                if (cacheDir == null) cacheDir = getCacheDir();
                File shareDir = new File(cacheDir, "shared_zips");
                if (!shareDir.exists()) shareDir.mkdirs();

                File zipFile = new File(shareDir, folder.getName() + ".zip");
                if (zipFile.exists()) zipFile.delete();

                zipFolder(folder, zipFile);

                mainHandler_ui.post(() -> {
                    try {
                        Uri uri = FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".provider", zipFile);
                        Intent shareIntent = new Intent(Intent.ACTION_SEND);
                        shareIntent.setType("application/zip");
                        shareIntent.putExtra(Intent.EXTRA_STREAM, uri);
                        shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(shareIntent, "Share " + folder.getName() + ".zip"));
                    } catch (Exception e) {
                        e.printStackTrace();
                        Toast.makeText(MainActivity.this, "Failed to share zip: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                e.printStackTrace();
                mainHandler_ui.post(() -> Toast.makeText(MainActivity.this, "Failed to compress folder: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void zipFolder(File srcFolder, File destZipFile) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(destZipFile);
             ZipOutputStream zos = new ZipOutputStream(fos)) {
            zipSubFolder(srcFolder, srcFolder.getName(), zos);
        }
    }

    private void zipSubFolder(File folder, String baseName, ZipOutputStream zos) throws IOException {
        File[] files = folder.listFiles();
        if (files == null || files.length == 0) {
            zos.putNextEntry(new ZipEntry(baseName + "/"));
            zos.closeEntry();
            return;
        }
        for (File file : files) {
            if (file.isDirectory()) {
                zipSubFolder(file, baseName + "/" + file.getName(), zos);
            } else {
                byte[] buffer = new byte[2048];
                try (FileInputStream fis = new FileInputStream(file)) {
                    zos.putNextEntry(new ZipEntry(baseName + "/" + file.getName()));
                    int length;
                    while ((length = fis.read(buffer)) > 0) {
                        zos.write(buffer, 0, length);
                    }
                    zos.closeEntry();
                }
            }
        }
    }

    private static class MenuOption {
        String title;
        int iconRes;
        MenuOption(String title, int iconRes) {
            this.title = title;
            this.iconRes = iconRes;
        }
    }

    private void renameFile(File file) {
        String displayPath = file.getParentFile() != null ? file.getParentFile().getAbsolutePath().replace(Environment.getExternalStorageDirectory().getAbsolutePath(), "Storage") : "Storage";
        if (!displayPath.endsWith("/")) displayPath += "/";

        showInputDialog("Rename", displayPath, file.getName(), "Rename", newName -> {
            if (newName.isEmpty()) return;
            if (!file.isDirectory() && !newName.contains(".")) newName += ".java";

            File newFile = new File(file.getParent(), newName);
            if (newFile.exists() && !newFile.getAbsolutePath().equalsIgnoreCase(file.getAbsolutePath())) {
                Toast.makeText(this, "File already exists!", Toast.LENGTH_SHORT).show();
                return;
            }

            String oldPath = file.getAbsolutePath();
            if (file.renameTo(newFile)) {
                String newPath = newFile.getAbsolutePath();
                // Update openFiles list
                for (int i = 0; i < openFiles.size(); i++) {
                    File f = openFiles.get(i);
                    FileEditorState movedState = fileStates.remove(f.getAbsolutePath());
                    if (f.getAbsolutePath().equals(oldPath)) {
                        openFiles.set(i, newFile);
                        if (movedState != null) fileStates.put(newFile.getAbsolutePath(), movedState);
                    } else if (f.getAbsolutePath().startsWith(oldPath + File.separator)) {
                        String relativeP = f.getAbsolutePath().substring(oldPath.length());
                        File renamed = new File(newPath + relativeP);
                        openFiles.set(i, renamed);
                        if (movedState != null) fileStates.put(renamed.getAbsolutePath(), movedState);
                    } else if (movedState != null) {
                        fileStates.put(f.getAbsolutePath(), movedState);
                    }
                }

                // Update expandedPaths
                Set<String> toUpdate = new HashSet<>();
                for (String path : expandedPaths) {
                    if (path.equals(oldPath) || path.startsWith(oldPath + File.separator)) {
                        toUpdate.add(path);
                    }
                }
                for (String path : toUpdate) {
                    expandedPaths.remove(path);
                    String relativePath = path.substring(oldPath.length());
                    expandedPaths.add(newPath + relativePath);
                }

                MediaScannerConnection.scanFile(this, new String[]{oldPath, newFile.getAbsolutePath()}, null, null);

                refreshFileList();
                updateTabs();
                saveEditorState();
                Toast.makeText(this, "Renamed", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Failed to rename", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void deleteFile(File file) {
        showConfirmDialog("Delete", "Are you sure you want to delete " + file.getName() + "?", "Delete", () -> {
            if (file.isDirectory() ? deleteRecursive(file) : file.delete()) {
                String path = file.getAbsolutePath();

                // Remove from openFiles
                List<File> toRemove = new ArrayList<>();
                for (File f : openFiles) {
                    if (f.getAbsolutePath().equals(path) || f.getAbsolutePath().startsWith(path + File.separator)) {
                        toRemove.add(f);
                    }
                }

                for (File f : toRemove) {
                    int idx = openFiles.indexOf(f);
                    fileStates.remove(f.getAbsolutePath());
                    openFiles.remove(idx);
                    if (currentFileIndex == idx) {
                        currentFileIndex = -1;
                        binding.codeEditor.setText("");
                    } else if (currentFileIndex > idx) {
                        currentFileIndex--;
                    }
                }

                // Remove from expandedPaths
                Set<String> toRemoveExp = new HashSet<>();
                for (String p : expandedPaths) {
                    if (p.equals(path) || p.startsWith(path + File.separator)) {
                        toRemoveExp.add(p);
                    }
                }
                expandedPaths.removeAll(toRemoveExp);

                MediaScannerConnection.scanFile(this, new String[]{path}, null, null);
                refreshFileList();
                updateTabs();
                saveEditorState();
                Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Failed to delete", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private boolean deleteRecursive(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        return file.delete();
    }

    private void showConfirmDialog(String title, String message, String confirmText, Runnable onConfirm) {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_confirm, null);
        TextView tvTitle = view.findViewById(R.id.dialogTitle);
        TextView tvMessage = view.findViewById(R.id.dialogMessage);
        View btnCancel = view.findViewById(R.id.btnCancel);
        View btnConfirm = view.findViewById(R.id.btnConfirm);
        TextView tvConfirm = (TextView) btnConfirm;

        tvTitle.setText(title);
        tvMessage.setText(message);
        tvConfirm.setText(confirmText);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(view)
                .create();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }

        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnConfirm.setOnClickListener(v -> {
            onConfirm.run();
            dialog.dismiss();
        });

        dialog.show();
    }

    private void openFile(File file) {
        // SQLite files are binary: opening them in the text editor and saving would corrupt them.
        // Open them in the Database Manager instead.
        if (file.isFile() && DbPaths.isDatabaseFileName(file.getName())) {
            Intent dbIntent = new Intent(this, DatabaseActivity.class);
            dbIntent.putExtra(DatabaseActivity.EXTRA_DB_PATH, file.getAbsolutePath());
            startActivity(dbIntent);
            return;
        }
        for (int i = 0; i < openFiles.size(); i++) {
            if (openFiles.get(i).getAbsolutePath().equals(file.getAbsolutePath())) {
                switchToFile(i);
                return;
            }
        }
        openFiles.add(file);
        switchToFile(openFiles.size() - 1);
    }

    private void switchToFile(int index) {
        if (currentFileIndex != -1 && currentFileIndex < openFiles.size()) {
            saveCurrentFile();
            stashCurrentEditorState();
        }
        currentFileIndex = index;
        File file = openFiles.get(index);
        loadFileIntoEditor(file);

        boolean isJava = file.getName().toLowerCase().endsWith(".java");

        EditorColorScheme scheme = binding.codeEditor.getColorScheme();

        if (isJava) {
            binding.codeEditor.setEditorLanguage(new CustomJavaLanguage());
            binding.btnRun.setEnabled(true);
            binding.btnRun.setAlpha(1.0f);
            scheme.setColor(EditorColorScheme.TEXT_NORMAL, getColor(R.color.ed_text));
        } else {
            binding.codeEditor.setEditorLanguage(new io.github.rosemoe.sora.lang.EmptyLanguage());
            binding.btnRun.setEnabled(false);
            binding.btnRun.setAlpha(0.4f);
            scheme.setColor(EditorColorScheme.TEXT_NORMAL, isNight() ? Color.WHITE : Color.BLACK);
        }

        updateTabs();
        saveEditorState();
    }

    private void saveCurrentFile() {
        if (currentFileIndex == -1 || openFiles.isEmpty()) return;
        writeFile(openFiles.get(currentFileIndex), binding.codeEditor.getText().toString());
    }

    private void updateTabs() {
        binding.tabContainer.removeAllViews();
        for (int i = 0; i < openFiles.size(); i++) {
            final int index = i;
            File file = openFiles.get(i);
            View tabView = LayoutInflater.from(this).inflate(R.layout.item_tab, binding.tabContainer, false);
            TextView tv = tabView.findViewById(R.id.tvTabName);
            View root = tabView.findViewById(R.id.tabRoot);
            ImageView btnClose = tabView.findViewById(R.id.btnRemoveTab);

            tv.setText(file.getName());
            if (i == currentFileIndex) {
                root.setBackgroundResource(R.drawable.bg_tab_active);
                tv.setTextColor(getColor(R.color.np_accent));
                btnClose.setColorFilter(getColor(R.color.np_accent));
            } else {
                root.setBackgroundResource(R.drawable.bg_tab_inactive);
                tv.setTextColor(getColor(R.color.np_muted));
                btnClose.setColorFilter(getColor(R.color.np_muted));
            }

            root.setOnClickListener(v -> switchToFile(index));
            btnClose.setOnClickListener(v -> closeTab(index));

            binding.tabContainer.addView(tabView);
        }

        // Refresh file list to update colors of open files
        if (binding.rvFiles.getAdapter() != null) {
            binding.rvFiles.getAdapter().notifyDataSetChanged();
        }

        binding.tabScroll.post(() -> {
            if (currentFileIndex != -1 && currentFileIndex < binding.tabContainer.getChildCount()) {
                View activeTab = binding.tabContainer.getChildAt(currentFileIndex);
                binding.tabScroll.smoothScrollTo(activeTab.getLeft(), 0);
            }
        });
    }

    private void closeTab(int index) {
        if (index == currentFileIndex) {
            saveCurrentFile();
        }

        boolean wasActive = (index == currentFileIndex);
        if (index < currentFileIndex) {
            currentFileIndex--;
        } else if (index == currentFileIndex) {
            currentFileIndex = -1;
        }

        fileStates.remove(openFiles.get(index).getAbsolutePath());
        openFiles.remove(index);

        if (openFiles.isEmpty()) {
            currentFileIndex = -1;
            binding.codeEditor.setText("");
            binding.btnRun.setEnabled(false);
            binding.btnRun.setAlpha(0.4f);
            updateTabs();
        } else {
            if (wasActive) {
                int nextIndex = Math.min(index, openFiles.size() - 1);
                switchToFile(nextIndex);
            } else {
                updateTabs();
            }
        }
        saveEditorState();
    }

    private void showNewFileDialog(File parentDir) {
        if (!checkStoragePermission() || parentDir == null) {
            Toast.makeText(this, "Storage permission is required", Toast.LENGTH_SHORT).show();
            requestStoragePermission();
            return;
        }
        String relativePath = parentDir.getAbsolutePath().replace(Environment.getExternalStorageDirectory().getAbsolutePath(), "Storage");
        if (!relativePath.endsWith("/")) relativePath += "/";

        showInputDialog("New Java File", relativePath, "", "Create", name -> {
            if (name.trim().isEmpty()) return;
            if (!name.contains(".")) name += ".java";

            File newFile = new File(parentDir, name);
            try {
                if (newFile.createNewFile()) {
                    if (name.endsWith(".java")) {
                        String pkgName = "";
                        if (npFolder != null && parentDir.getAbsolutePath().startsWith(npFolder.getAbsolutePath())) {
                            String rel = parentDir.getAbsolutePath().substring(npFolder.getAbsolutePath().length());
                            if (rel.startsWith(File.separator)) rel = rel.substring(1);
                            if (!rel.isEmpty()) {
                                pkgName = rel.replace(File.separatorChar, '.');
                            }
                        }
                        String content = (!pkgName.isEmpty() ? "package " + pkgName + ";\n\n" : "") +
                                "public class " + name.replace(".java", "") + " {\n" +
                                "    public static void main(String[] args) {\n" +
                                "        \n" +
                                "    }\n" +
                                "}";
                        writeFile(newFile, content);
                    } else {
                        writeFile(newFile, "");
                    }
                    expandedPaths.add(parentDir.getAbsolutePath());
                    refreshFileList();
                    openFile(newFile);
                } else {
                    Toast.makeText(this, "File already exists", Toast.LENGTH_SHORT).show();
                }
            } catch (IOException e) {
                Toast.makeText(this, "Error creating file", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showNewFolderDialog(File parentDir) {
        if (!checkStoragePermission() || parentDir == null) {
            Toast.makeText(this, "Storage permission is required", Toast.LENGTH_SHORT).show();
            requestStoragePermission();
            return;
        }
        String relativePath = parentDir.getAbsolutePath().replace(Environment.getExternalStorageDirectory().getAbsolutePath(), "Storage");
        if (!relativePath.endsWith("/")) relativePath += "/";

        showInputDialog("New Folder", relativePath, "", "Create", name -> {
            if (name.trim().isEmpty()) return;
            File newFolder = new File(parentDir, name);
            if (newFolder.mkdirs()) {
                expandedPaths.add(parentDir.getAbsolutePath());
                refreshFileList();
                Toast.makeText(this, "Folder created", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Failed to create folder", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private interface InputDialogCallback {
        void onConfirm(String text);
    }

    private void showInputDialog(String title, String subtitle, String initialText, String confirmButtonText, InputDialogCallback callback) {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_input, null);
        TextView tvTitle = view.findViewById(R.id.dialogTitle);
        TextView tvSubtitle = view.findViewById(R.id.dialogSubtitle);
        EditText etInput = view.findViewById(R.id.dialogInput);
        View btnCancel = view.findViewById(R.id.btnCancel);
        View btnConfirm = view.findViewById(R.id.btnConfirm);
        TextView tvConfirm = (TextView) btnConfirm;

        tvTitle.setText(title);
        if (subtitle != null && !subtitle.isEmpty()) {
            tvSubtitle.setText(subtitle);
            tvSubtitle.setVisibility(View.VISIBLE);
        } else {
            tvSubtitle.setVisibility(View.GONE);
        }
        etInput.setText(initialText);
        if (initialText != null && !initialText.isEmpty()) {
            etInput.setSelection(initialText.length());
        }
        tvConfirm.setText(confirmButtonText);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(view)
                .create();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }

        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnConfirm.setOnClickListener(v -> {
            String input = etInput.getText().toString().trim();
            if (!input.isEmpty()) {
                callback.onConfirm(input);
                dialog.dismiss();
            }
        });

        etInput.requestFocus();
        dialog.show();
        etInput.postDelayed(() -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(etInput, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 100);
    }

    private String readFile(File file) {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(file)))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append("\n");
            }
        } catch (IOException e) { e.printStackTrace(); }
        return sb.toString();
    }

    private void writeFile(File file, String content) {
        // Try saving back to content URI if it exists
        String uriString = externalFileUris.get(file.getAbsolutePath());
        if (uriString != null) {
            try {
                Uri uri = Uri.parse(uriString);
                try (OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
                    if (os != null) {
                        os.write(content.getBytes());
                    }
                }
            } catch (Exception e) {
                // If saving to URI fails (e.g. no permission), we still save to local cache
                e.printStackTrace();
            }
        }

        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(content.getBytes());
            // Scan file so it appears in File Manager
            MediaScannerConnection.scanFile(this, new String[]{file.getAbsolutePath()}, null, null);
        } catch (IOException e) { e.printStackTrace(); }
    }

    private void saveEditorState() {
        SharedPreferences pref = getSharedPreferences("editor_prefs", MODE_PRIVATE);
        SharedPreferences.Editor editor = pref.edit();

        JSONArray filesArray = new JSONArray();
        for (File file : openFiles) {
            filesArray.put(file.getAbsolutePath());
        }

        // Save external URI mappings
        org.json.JSONObject uriMap = new org.json.JSONObject();
        for (java.util.Map.Entry<String, String> entry : externalFileUris.entrySet()) {
            try {
                uriMap.put(entry.getKey(), entry.getValue());
            } catch (JSONException ignored) {}
        }

        editor.putString("open_files", filesArray.toString());
        editor.putInt("current_index", currentFileIndex);
        editor.putString("external_uris", uriMap.toString());
        editor.apply();
    }

    private void loadEditorState() {
        SharedPreferences pref = getSharedPreferences("editor_prefs", MODE_PRIVATE);
        String openFilesJson = pref.getString("open_files", null);
        int savedIndex = pref.getInt("current_index", -1);
        String urisJson = pref.getString("external_uris", null);

        if (urisJson != null) {
            try {
                org.json.JSONObject uriMap = new org.json.JSONObject(urisJson);
                java.util.Iterator<String> keys = uriMap.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    externalFileUris.put(key, uriMap.getString(key));
                }
            } catch (JSONException ignored) {}
        }

        if (openFilesJson != null) {
            try {
                JSONArray array = new JSONArray(openFilesJson);
                openFiles.clear();
                for (int i = 0; i < array.length(); i++) {
                    File file = new File(array.getString(i));
                    if (file.exists()) {
                        openFiles.add(file);
                    }
                }
            } catch (JSONException e) {
                e.printStackTrace();
            }
        }

        if (!openFiles.isEmpty()) {
            currentFileIndex = (savedIndex >= 0 && savedIndex < openFiles.size()) ? savedIndex : 0;
            File file = openFiles.get(currentFileIndex);
            loadFileIntoEditor(file);
            updateTabs();
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void termStatus(String label, int colorRes) {
        if (terminalStatusView == null) return;
        terminalStatusView.setText("\u25CF " + label);
        terminalStatusView.setTextColor(getColor(colorRes));
    }

    private void termScrollToEnd() {
        if (terminalScrollView != null) {
            terminalScrollView.post(() -> terminalScrollView.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void termAppend(CharSequence text, int colorRes, boolean bold) {
        if (dialogTerminalView == null || text.length() == 0) return;
        isInternalChange = true;
        android.text.SpannableString sp = new android.text.SpannableString(text);
        sp.setSpan(new android.text.style.ForegroundColorSpan(getColor(colorRes)), 0, sp.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (bold) {
            sp.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, sp.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        dialogTerminalView.append(sp);
        outputEndIndex = dialogTerminalView.getText().length();
        dialogTerminalView.setSelection(outputEndIndex);
        isInternalChange = false;
        termScrollToEnd();
    }

    private void termReset() {
        if (dialogTerminalView == null) return;
        isProgramRunning = false;
        hideKeyboardForTerminal();
        isInternalChange = true;
        dialogTerminalView.setText("");
        outputEndIndex = 0;
        isInternalChange = false;
        termStatus("Compiling", R.color.term_system);
        termAppend("\u203A Compiling\u2026\n", R.color.term_muted, false);
    }

    private void termAppendCompilerErrors(String errors) {
        Pattern head = Pattern.compile("^\\d+\\.\\s+(ERROR|WARNING).*");
        for (String line : errors.split("\n")) {
            if (head.matcher(line).matches()) {
                termAppend(line + "\n", line.contains("WARNING") ? R.color.term_system : R.color.term_error, true);
            } else if (line.startsWith("----------")) {
                termAppend("\n", R.color.term_muted, false);
            } else if (line.trim().startsWith("^")) {
                termAppend(line + "\n", R.color.term_error, false);
            } else {
                termAppend(line + "\n", R.color.term_text, false);
            }
        }
    }

    private OutputStream termStream(final int colorRes) {
        return new OutputStream() {
            @Override
            public void write(int b) {
                write(new byte[]{(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] b, int off, int len) {
                final String text = new String(b, off, len, java.nio.charset.StandardCharsets.UTF_8);
                mainHandler_ui.post(() -> termAppend(text, colorRes, false));
            }
        };
    }

    private void showTerminalDialog() {
        View terminalViewLayout = LayoutInflater.from(this).inflate(R.layout.dialog_terminal, null);
        dialogTerminalView = terminalViewLayout.findViewById(R.id.terminalView);
        terminalScrollView = terminalViewLayout.findViewById(R.id.terminalScroll);
        terminalStatusView = null;
        final View header = terminalViewLayout.findViewById(R.id.terminalHeader);

        dialogTerminalView.setTextIsSelectable(false);
        dialogTerminalView.setLongClickable(false);
        dialogTerminalView.setCursorVisible(false);
        dialogTerminalView.setFilters(new InputFilter[]{(source, start, end, dest, dstart, dend) -> {
            if (isInternalChange) return null;
            if (!isProgramRunning) return "";
            if (dstart < outputEndIndex) return "";
            return null;
        }});

        termReset();

        AlertDialog dialog = new AlertDialog.Builder(this, R.style.Theme_NPJAVA_Terminal)
                .setView(terminalViewLayout)
                .setCancelable(true)
                .create();

        if (dialog.getWindow() != null) {
            android.view.Window window = dialog.getWindow();
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);

            WindowCompat.setDecorFitsSystemWindows(window, false);
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(getColor(R.color.term_bg)));

            WindowInsetsControllerCompat dialogController = WindowCompat.getInsetsController(window, window.getDecorView());
            dialogController.show(WindowInsetsCompat.Type.systemBars());
            dialogController.setAppearanceLightStatusBars(!isNight());
            dialogController.setAppearanceLightNavigationBars(!isNight());

            ViewCompat.setOnApplyWindowInsetsListener(terminalViewLayout, (v, insets) -> {
                int top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top;
                int bottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
                if (bottom == 0) {
                    bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
                }
                header.getLayoutParams().height = dp(52) + top;
                header.setPadding(header.getPaddingLeft(), top, header.getPaddingRight(), 0);
                header.requestLayout();
                v.setPadding(0, 0, 0, bottom);
                return insets;
            });
        }

        dialogTerminalView.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (isInternalChange) return;
                String text = s.toString();
                if (text.length() > outputEndIndex && text.endsWith("\n")) {
                    String input = text.substring(outputEndIndex);
                    if (pipedOutputStream != null) {
                        try {
                            pipedOutputStream.write(input.getBytes());
                            pipedOutputStream.flush();
                        } catch (IOException e) {
                            e.printStackTrace();
                        }
                    }
                    outputEndIndex = text.length();
                }
            }
        });

        // Prevent deleting output and keep cursor at end
        dialogTerminalView.setOnKeyListener((v, keyCode, event) -> {
            if (!isProgramRunning) return true;
            if (keyCode == KeyEvent.KEYCODE_DEL && event.getAction() == KeyEvent.ACTION_DOWN) {
                if (dialogTerminalView.getSelectionStart() <= outputEndIndex) {
                    return true;
                }
            }
            return false;
        });

        dialogTerminalView.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private final int touchSlop = ViewConfiguration.get(MainActivity.this).getScaledTouchSlop();
            private boolean isScroll = false;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        isScroll = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(event.getRawX() - downX) > touchSlop || Math.abs(event.getRawY() - downY) > touchSlop) {
                            isScroll = true;
                        }
                        return false;
                    case MotionEvent.ACTION_UP:
                        v.performClick();
                        if (!isScroll) {
                            if (isProgramRunning) {
                                int length = dialogTerminalView.getText().length();
                                if (length >= outputEndIndex) {
                                    dialogTerminalView.setSelection(length);
                                }
                                showKeyboardForTerminal();
                            } else {
                                hideKeyboardForTerminal();
                            }
                            return true;
                        }
                        break;
                }
                return false;
            }
        });

        dialogTerminalView.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                if (isProgramRunning) {
                    showKeyboardForTerminal();
                } else {
                    hideKeyboardForTerminal();
                }
            }
        });

        // Disable text selection completely in output window
        dialogTerminalView.setCustomSelectionActionModeCallback(new android.view.ActionMode.Callback() {
            @Override
            public boolean onCreateActionMode(android.view.ActionMode mode, android.view.Menu menu) {
                return false;
            }

            @Override
            public boolean onPrepareActionMode(android.view.ActionMode mode, android.view.Menu menu) {
                return false;
            }

            @Override
            public boolean onActionItemClicked(android.view.ActionMode mode, android.view.MenuItem item) {
                return false;
            }

            @Override
            public void onDestroyActionMode(android.view.ActionMode mode) {}
        });

        dialogTerminalView.setCustomInsertionActionModeCallback(new android.view.ActionMode.Callback() {
            @Override
            public boolean onCreateActionMode(android.view.ActionMode mode, android.view.Menu menu) {
                return false;
            }

            @Override
            public boolean onPrepareActionMode(android.view.ActionMode mode, android.view.Menu menu) {
                return false;
            }

            @Override
            public boolean onActionItemClicked(android.view.ActionMode mode, android.view.MenuItem item) {
                return false;
            }

            @Override
            public void onDestroyActionMode(android.view.ActionMode mode) {}
        });

        terminalViewLayout.findViewById(R.id.btnCloseTerminal).setOnClickListener(v -> dialog.dismiss());

        terminalViewLayout.findViewById(R.id.btnCopyTerminal).setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Terminal output", dialogTerminalView.getText().toString()));
                Toast.makeText(this, "Output copied", Toast.LENGTH_SHORT).show();
            }
        });

        terminalViewLayout.findViewById(R.id.btnRefreshTerminal).setOnClickListener(v -> {
            termReset();
            saveCurrentFile();
            String code = binding.codeEditor.getText().toString();
            if (!code.trim().isEmpty() && androidJarFile != null && androidJarFile.exists()) {
                ExecutorService executor = Executors.newSingleThreadExecutor();
                executor.execute(() -> compileAndRunRealJava(code));
            }
        });

        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
    }

    private void extractAndroidJar() {
        androidJarFile = new File(getFilesDir(), "android.jar");
        if (androidJarFile.exists()) return;
        try {
            InputStream is = getAssets().open("android.jar");
            FileOutputStream fos = new FileOutputStream(androidJarFile);
            byte[] buffer = new byte[1024];
            int len;
            while ((len = is.read(buffer)) > 0) {
                fos.write(buffer, 0, len);
            }
            fos.close();
            is.close();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void findClassFiles(File dir, List<File> classFiles) {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory()) {
                    findClassFiles(f, classFiles);
                } else if (f.getName().endsWith(".class")) {
                    classFiles.add(f);
                }
            }
        }
    }

    private void copyClassFilesToStorage(File classesDir, File targetFolder) {
        if (classesDir == null || !classesDir.exists() || targetFolder == null) return;
        List<File> classFiles = new ArrayList<>();
        findClassFiles(classesDir, classFiles);
        int baseLen = classesDir.getAbsolutePath().length();

        List<String> scannedPaths = new ArrayList<>();
        for (File cf : classFiles) {
            String relPath = cf.getAbsolutePath().substring(baseLen);
            if (relPath.startsWith(File.separator)) {
                relPath = relPath.substring(1);
            }
            File destFile = new File(targetFolder, relPath);
            File parent = destFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try (InputStream is = new FileInputStream(cf);
                 OutputStream os = new FileOutputStream(destFile)) {
                byte[] buf = new byte[1024];
                int len;
                while ((len = is.read(buf)) > 0) {
                    os.write(buf, 0, len);
                }
                scannedPaths.add(destFile.getAbsolutePath());
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        if (!scannedPaths.isEmpty()) {
            MediaScannerConnection.scanFile(this, scannedPaths.toArray(new String[0]), null, null);
        }
    }

    private boolean isValidJavaFileName(String fileName) {
        return fileName != null && fileName.matches("^[A-Za-z_$][A-Za-z0-9_$]*\\.java$");
    }

    private void collectJavaFiles(File dir, List<File> javaFiles) {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory()) {
                    collectJavaFiles(f, javaFiles);
                } else if (f.isFile() && isValidJavaFileName(f.getName())) {
                    javaFiles.add(f);
                }
            }
        }
    }


    // =====================================================================
    //  SWING / AWT SUPPORT
    //  Android has no javax.swing / java.awt. A precompiled emulator library
    //  (npx.swing / npx.awt / npx.applet ..., assets/swing_shim.jar) provides them.
    //  When user code uses "javax.swing", "java.awt" etc., those names are rewritten
    //  to npx.* and the program runs on top of Android views.
    // =====================================================================
    private static final Object swingLock = new Object();
    private static final Pattern SWING_USE = Pattern.compile("\\b(javax\\.swing|java\\.awt|java\\.applet|java\\.beans)\\b|\\bextends\\s+(?:java\\.lang\\.)?Thread\\b|\\bnew\\s+(?:java\\.lang\\.)?Thread\\s*\\(|\\bSystem\\s*\\.\\s*exit\\s*\\(");

    private boolean needsSwing(String code) {
        return code != null && SWING_USE.matcher(code).find();
    }

    /**
     * javax.swing -> npx.swing, java.awt -> npx.awt, java.applet -> npx.applet (line numbers stay the same).
     * Also: Thread -> npx.lang.NThread (Java-style thread names, program waits for threads)
     * and System.exit() -> npx.awt.Rt.exit() (so the whole app is not killed).
     */
    private String swingTransform(String code) {
        String c = code.replaceAll("\\bjavax\\.swing\\b", "npx.swing")
                .replaceAll("\\bjava\\.awt\\b", "npx.awt")
                .replaceAll("\\bjava\\.applet\\b", "npx.applet")
                .replaceAll("\\bjava\\.beans\\b", "npx.beans");
        // repair "import javax.swing.;" (missing *) into "import ...*;"
        c = c.replaceAll("(?m)^(\\s*import\\s+(?:static\\s+)?[\\w.]+)\\.\\s*;", "$1.*;");
        c = c.replaceAll("\\bextends\\s+(?:java\\.lang\\.)?Thread\\b", "extends npx.lang.NThread");
        c = c.replaceAll("\\bnew\\s+(?:java\\.lang\\.)?Thread\\s*\\(", "new npx.lang.NThread(");
        c = c.replaceAll("\\bSystem\\s*\\.\\s*exit\\s*\\(", "npx.awt.Rt.exit(");
        return c;
    }

    private String unSwing(String s) {
        if (s == null) return null;
        return s.replace("npx.awt.Rt.exit(", "System.exit(")
                .replace("npx.lang.NThread", "Thread")
                .replace("npx.swing", "javax.swing")
                .replace("npx.awt", "java.awt")
                .replace("npx.applet", "java.applet")
                .replace("npx.beans", "java.beans");
    }

    // =====================================================================
    //  LAMBDA SUPPORT
    //  The bundled android.jar has no java.lang.invoke.LambdaMetafactory, so ECJ cannot compile
    //  lambdas. Common listener / Runnable lambdas are rewritten into anonymous classes first.
    // =====================================================================
    // {key (method / constructor / declared type), interface, method name, parameter types (comma separated)}
    private static final String[][] LAMBDA_TARGETS = {
            {"addActionListener", "npx.awt.event.ActionListener", "actionPerformed", "npx.awt.event.ActionEvent"},
            {"ActionListener", "npx.awt.event.ActionListener", "actionPerformed", "npx.awt.event.ActionEvent"},
            {"Timer", "npx.awt.event.ActionListener", "actionPerformed", "npx.awt.event.ActionEvent"},
            {"addItemListener", "npx.awt.event.ItemListener", "itemStateChanged", "npx.awt.event.ItemEvent"},
            {"ItemListener", "npx.awt.event.ItemListener", "itemStateChanged", "npx.awt.event.ItemEvent"},
            {"addChangeListener", "npx.swing.event.ChangeListener", "stateChanged", "npx.swing.event.ChangeEvent"},
            {"ChangeListener", "npx.swing.event.ChangeListener", "stateChanged", "npx.swing.event.ChangeEvent"},
            {"addListSelectionListener", "npx.swing.event.ListSelectionListener", "valueChanged", "npx.swing.event.ListSelectionEvent"},
            {"ListSelectionListener", "npx.swing.event.ListSelectionListener", "valueChanged", "npx.swing.event.ListSelectionEvent"},
            {"addAdjustmentListener", "npx.awt.event.AdjustmentListener", "adjustmentValueChanged", "npx.awt.event.AdjustmentEvent"},
            {"addTextListener", "npx.awt.event.TextListener", "textValueChanged", "npx.awt.event.TextEvent"},
            {"Runnable", "java.lang.Runnable", "run", ""},
            {"invokeLater", "java.lang.Runnable", "run", ""},
            {"invokeAndWait", "java.lang.Runnable", "run", ""},
            {"Thread", "java.lang.Runnable", "run", ""},
            {"NThread", "java.lang.Runnable", "run", ""},
    };

    /** Replaces comments, string and char literals by spaces (same length) so brackets can be scanned safely. */
    private static String maskJava(String s) {
        char[] c = s.toCharArray();
        int n = c.length, i = 0;
        while (i < n) {
            char ch = c[i];
            if (ch == '/' && i + 1 < n && c[i + 1] == '/') {
                while (i < n && c[i] != '\n') c[i++] = ' ';
            } else if (ch == '/' && i + 1 < n && c[i + 1] == '*') {
                c[i++] = ' '; c[i++] = ' ';
                while (i < n && !(c[i] == '*' && i + 1 < n && c[i + 1] == '/')) { if (c[i] != '\n') c[i] = ' '; i++; }
                if (i < n) { c[i++] = ' '; if (i < n) c[i++] = ' '; }
            } else if (ch == '"' || ch == '\'') {
                char q = ch; c[i++] = ' ';
                while (i < n && c[i] != q && c[i] != '\n') { if (c[i] == '\\' && i + 1 < n) { c[i++] = ' '; } c[i++] = ' '; }
                if (i < n && c[i] == q) c[i++] = ' ';
            } else i++;
        }
        return new String(c);
    }

    private static int matchClose(String m, int open) {
        char o = m.charAt(open), cl = o == '(' ? ')' : o == '{' ? '}' : ']';
        int d = 0;
        for (int i = open; i < m.length(); i++) {
            char c = m.charAt(i);
            if (c == o) d++; else if (c == cl) { d--; if (d == 0) return i; }
        }
        return -1;
    }

    /** Name of the class enclosing position pos, "" if unknown / anonymous class. */
    private static String enclosingClass(String m, int pos) {
        ArrayList<String> st = new ArrayList<>();
        int boundary = 0;
        Pattern cls = Pattern.compile("\\b(?:class|interface|enum)\\s+([A-Za-z_]\\w*)");
        Pattern anon = Pattern.compile("\\bnew\\s+[\\w.<>,\\s]+\\([^;{}]*\\)\\s*$");
        for (int i = 0; i < pos; i++) {
            char c = m.charAt(i);
            if (c == '{') {
                String head = m.substring(boundary, i);
                Matcher cm = cls.matcher(head);
                String name = null;
                while (cm.find()) name = cm.group(1);
                if (name != null) st.add(name);
                else if (anon.matcher(head).find()) st.add("#");
                else st.add("");
                boundary = i + 1;
            } else if (c == '}') {
                if (!st.isEmpty()) st.remove(st.size() - 1);
                boundary = i + 1;
            } else if (c == ';') boundary = i + 1;
        }
        for (int k = st.size() - 1; k >= 0; k--) {
            String f = st.get(k);
            if (f.equals("#")) return "";
            if (!f.isEmpty()) return f;
        }
        return "";
    }

    private static String replaceThis(String block, String outer) {
        if (outer.isEmpty()) return block;
        String m = maskJava(block);
        Matcher t = Pattern.compile("\\bthis\\b").matcher(m);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (t.find()) {
            // leave "Outer.this" / "x.this" untouched
            int p = t.start() - 1;
            while (p >= 0 && Character.isWhitespace(m.charAt(p))) p--;
            if (p >= 0 && m.charAt(p) == '.') continue;
            sb.append(block, last, t.start()).append(outer).append(".this");
            last = t.end();
        }
        sb.append(block.substring(last));
        return sb.toString();
    }

    private String desugarLambdas(String code) {
        if (!code.contains("->")) return code;
        Pattern cand = Pattern.compile("(\\(\\s*[\\w<>\\[\\].?,\\s]*\\)|[A-Za-z_]\\w*)\\s*->");
        int pos = 0, guard = 0;
        while (guard++ < 500) {
            String m = maskJava(code);
            Matcher cm = cand.matcher(m);
            if (!cm.find(pos)) break;
            int s = cm.start(), arrow = m.indexOf("->", cm.start(1) + cm.group(1).length());
            pos = cm.end();

            // --- context: what is this lambda passed to / assigned to? ---
            int j = s - 1;
            while (j >= 0 && Character.isWhitespace(m.charAt(j))) j--;
            if (j < 0) continue;
            String key = null;
            char pc = m.charAt(j);
            if (pc == '=') {
                if (j > 0 && "=!<>+-*/%&|^".indexOf(m.charAt(j - 1)) >= 0) continue;
                Matcher dm = Pattern.compile("([\\w.]+)(?:<[^;=]*>)?\\s+\\w+\\s*$").matcher(m.substring(Math.max(0, j - 120), j));
                if (dm.find()) { String t = dm.group(1); key = t.substring(t.lastIndexOf('.') + 1); }
            } else if (pc == '(' || pc == ',') {
                int d = 0, i = j;
                if (pc == '(') i = j + 1;   // lambda is first argument; '(' is the call paren itself
                int open = -1;
                if (pc == '(') open = j;
                else {
                    for (i = j - 1; i >= 0; i--) {
                        char c = m.charAt(i);
                        if (c == ')') d++;
                        else if (c == '(') { if (d == 0) { open = i; break; } d--; }
                        else if (d == 0 && (c == ';' || c == '{' || c == '}')) break;
                    }
                }
                if (open > 0) {
                    int k = open - 1;
                    while (k >= 0 && Character.isWhitespace(m.charAt(k))) k--;
                    int e = k;
                    while (k >= 0 && (Character.isJavaIdentifierPart(m.charAt(k)))) k--;
                    if (e > k) key = m.substring(k + 1, e + 1);
                }
            }
            if (key == null) continue;
            String[] target = null;
            for (String[] t : LAMBDA_TARGETS) if (t[0].equals(key)) { target = t; break; }
            if (target == null) continue;

            // --- parameters ---
            String pr = cm.group(1);
            List<String> names = new ArrayList<>();
            if (pr.startsWith("(")) {
                String inner = pr.substring(1, pr.length() - 1).trim();
                if (!inner.isEmpty()) for (String p : inner.split(",")) {
                    String[] parts = p.trim().split("\\s+");
                    names.add(parts[parts.length - 1]);
                }
            } else names.add(pr);
            String[] ptypes = target[3].isEmpty() ? new String[0] : target[3].split(",");
            if (names.size() != ptypes.length) continue;

            // --- body ---
            int b = arrow + 2;
            while (b < m.length() && Character.isWhitespace(m.charAt(b))) b++;
            if (b >= m.length()) continue;
            String block;
            int end;
            if (m.charAt(b) == '{') {
                int cl = matchClose(m, b);
                if (cl < 0) continue;
                block = code.substring(b, cl + 1);
                end = cl + 1;
            } else {
                int d = 0, i = b;
                for (; i < m.length(); i++) {
                    char c = m.charAt(i);
                    if (c == '(' || c == '[' || c == '{') d++;
                    else if (c == ')' || c == ']' || c == '}') { if (d == 0) break; d--; }
                    else if (d == 0 && (c == ',' || c == ';')) break;
                }
                String expr = code.substring(b, i).trim();
                if (expr.isEmpty()) continue;
                block = "{ " + expr + "; }";
                end = i;
            }
            block = replaceThis(block, enclosingClass(m, s));

            StringBuilder sig = new StringBuilder();
            for (int i = 0; i < names.size(); i++) { if (i > 0) sig.append(", "); sig.append(ptypes[i]).append(' ').append(names.get(i)); }
            String head = "new " + target[1] + "() { public void " + target[2] + "(" + sig + ") ";
            code = code.substring(0, s) + head + block + " }" + code.substring(end);
            pos = s + head.length();   // rescan inside the new body for nested lambdas
        }
        return code;
    }

    private static final String LAMBDA_STUB_B64 = "yv66vgAAADQAIgoAAgADBwAEDAAFAAYBABBqYXZhL2xhbmcvT2JqZWN0AQAGPGluaXQ+AQADKClWBwAIAQAiamF2YS9sYW5nL2ludm9rZS9MYW1iZGFNZXRhZmFjdG9yeQEAEUZMQUdfU0VSSUFMSVpBQkxFAQABSQEADUNvbnN0YW50VmFsdWUDAAAAAQEADEZMQUdfTUFSS0VSUwMAAAACAQAMRkxBR19CUklER0VTAwAAAAQBAARDb2RlAQAPTGluZU51bWJlclRhYmxlAQALbWV0YWZhY3RvcnkBAMwoTGphdmEvbGFuZy9pbnZva2UvTWV0aG9kSGFuZGxlcyRMb29rdXA7TGphdmEvbGFuZy9TdHJpbmc7TGphdmEvbGFuZy9pbnZva2UvTWV0aG9kVHlwZTtMamF2YS9sYW5nL2ludm9rZS9NZXRob2RUeXBlO0xqYXZhL2xhbmcvaW52b2tlL01ldGhvZEhhbmRsZTtMamF2YS9sYW5nL2ludm9rZS9NZXRob2RUeXBlOylMamF2YS9sYW5nL2ludm9rZS9DYWxsU2l0ZTsBAApFeGNlcHRpb25zBwAXAQAqamF2YS9sYW5nL2ludm9rZS9MYW1iZGFDb252ZXJzaW9uRXhjZXB0aW9uAQAOYWx0TWV0YWZhY3RvcnkBAIYoTGphdmEvbGFuZy9pbnZva2UvTWV0aG9kSGFuZGxlcyRMb29rdXA7TGphdmEvbGFuZy9TdHJpbmc7TGphdmEvbGFuZy9pbnZva2UvTWV0aG9kVHlwZTtbTGphdmEvbGFuZy9PYmplY3Q7KUxqYXZhL2xhbmcvaW52b2tlL0NhbGxTaXRlOwEAClNvdXJjZUZpbGUBABZMYW1iZGFNZXRhZmFjdG9yeS5qYXZhAQAMSW5uZXJDbGFzc2VzBwAeAQAlamF2YS9sYW5nL2ludm9rZS9NZXRob2RIYW5kbGVzJExvb2t1cAcAIAEAHmphdmEvbGFuZy9pbnZva2UvTWV0aG9kSGFuZGxlcwEABkxvb2t1cAAxAAcAAgAAAAMAGQAJAAoAAQALAAAAAgAMABkADQAKAAEACwAAAAIADgAZAA8ACgABAAsAAAACABAAAwACAAUABgABABEAAAAdAAEAAQAAAAUqtwABsQAAAAEAEgAAAAYAAQAAAAMACQATABQAAgARAAAAGgABAAYAAAACAbAAAAABABIAAAAGAAEAAAAFABUAAAAEAAEAFgCJABgAGQACABEAAAAaAAEABAAAAAIBsAAAAAEAEgAAAAYAAQAAAAYAFQAAAAQAAQAWAAIAGgAAAAIAGwAcAAAACgABAB0AHwAhABk=";

    /**
     * Fallback for lambdas the rewriter above does not know: a stub of LambdaMetafactory lets ECJ compile
     * them to invokedynamic; dx is told to target API 26 so it keeps them (ART runs them natively).
     */
    private File ensureLambdaStub() {
        File dir = new File(getFilesDir(), "lambdastub");
        File f = new File(dir, "java/lang/invoke/LambdaMetafactory.class");
        try {
            if (!f.exists()) {
                f.getParentFile().mkdirs();
                try (FileOutputStream fo = new FileOutputStream(f)) {
                    fo.write(android.util.Base64.decode(LAMBDA_STUB_B64, android.util.Base64.DEFAULT));
                }
            }
        } catch (Throwable t) {
            t.printStackTrace();
        }
        return dir;
    }

    private void dxTargetApi26(Arguments a) {
        try { Arguments.class.getField("minSdkVersion").setInt(a, 26); } catch (Throwable ignored) {}
    }

    // Version of assets/swing_shim.jar. Changes whenever the jar changes, so the cached dex is rebuilt.
    private static final String SHIM_VERSION = "5f747a19aa07";

    /**
     * Prepares the precompiled Swing/AWT/Applet library (assets/swing_shim.jar): copies it to
     * filesDir/swingshim and converts it to a dex once (cached).
     * Returns {jarFile (for ECJ classpath), dexFile (loaded at runtime)}, or null on error.
     */
    private File[] ensureSwingShim(Runnable unused) {
        synchronized (swingLock) {
            File base = new File(getFilesDir(), "swingshim");
            File jar = new File(base, "swing_shim.jar");
            File dex = new File(base, "swing_shim.dex");
            File ver = new File(base, "version.txt");
            try {
                if (jar.exists() && dex.exists() && ver.exists() && SHIM_VERSION.equals(readFile(ver).trim())) {
                    return new File[]{jar, dex};
                }
                deleteRecursive(base);
                base.mkdirs();
                try (InputStream in = getAssets().open("swing_shim.jar");
                     FileOutputStream fo = new FileOutputStream(jar)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
                }
                Arguments dxArgs = new Arguments();
                dxArgs.outName = dex.getAbsolutePath();
                dxArgs.fileNames = new String[]{jar.getAbsolutePath()};
                dxArgs.strictNameCheck = false;
                int r = com.android.dx.command.dexer.Main.run(dxArgs);
                if (r != 0 || !dex.exists()) throw new Exception("Swing library dexing failed (" + r + ")");
                dex.setReadOnly();
                try (FileOutputStream fo = new FileOutputStream(ver)) {
                    fo.write(SHIM_VERSION.getBytes("UTF-8"));
                }
                return new File[]{jar, dex};
            } catch (Throwable t) {
                t.printStackTrace();
                deleteRecursive(base);
                swingShimError = String.valueOf(t.getMessage() != null ? t.getMessage() : t);
                return null;
            }
        }
    }

    private volatile String swingShimError = "";

    private void compileAndRunRealJava(String sourceCode) {
        try {
            boolean usesSwing = false;
            if (needsSwing(sourceCode)) {
                sourceCode = swingTransform(sourceCode);
                usesSwing = true;
            }
            sourceCode = desugarLambdas(sourceCode);

            File workspace = new File(getFilesDir(), "workspace");
            deleteRecursive(workspace);
            workspace.mkdirs();

            File srcDir = new File(workspace, "src");
            srcDir.mkdirs();

            File classesDir = new File(workspace, "classes");
            classesDir.mkdirs();

            String packageName = "";
            Matcher pkgMatcher = Pattern.compile("^\\s*package\\s+([a-zA-Z0-9_.]+)\\s*;", Pattern.MULTILINE).matcher(sourceCode);
            if (pkgMatcher.find()) {
                String pkgGroup = pkgMatcher.group(1);
                if (pkgGroup != null) {
                    packageName = pkgGroup.trim();
                }
            }

            String className = "Main";
            // Priority 1: Check for public class
            Matcher publicClassMatcher = Pattern.compile("public\\s+class\\s+([A-Za-z0-9_]+)").matcher(sourceCode);
            if (publicClassMatcher.find()) {
                className = publicClassMatcher.group(1);
            } else {
                // Priority 2: Check for class containing main method
                int mainPos = sourceCode.indexOf("public static void main");
                if (mainPos != -1) {
                    String beforeMain = sourceCode.substring(0, mainPos);
                    Matcher classMatcher = Pattern.compile("class\\s+([A-Za-z0-9_]+)").matcher(beforeMain);
                    while (classMatcher.find()) {
                        className = classMatcher.group(1);
                    }
                } else {
                    // Priority 3: Just pick the first class found
                    Matcher matcher = Pattern.compile("class\\s+([A-Za-z0-9_]+)").matcher(sourceCode);
                    if (matcher.find()) {
                        className = matcher.group(1);
                    }
                }
            }

            String fullClassName = packageName.isEmpty() ? className : packageName + "." + className;

            // Write active source file
            File targetDir = packageName.isEmpty() ? srcDir : new File(srcDir, packageName.replace('.', '/'));
            targetDir.mkdirs();

            File activeSrcFile = new File(targetDir, className + ".java");
            FileOutputStream fos = new FileOutputStream(activeSrcFile);
            fos.write(sourceCode.getBytes());
            fos.close();

            // Copy other valid project .java files into workspace/src so ECJ can resolve dependencies
            List<File> projectJavaFiles = new ArrayList<>();
            if (npFolder != null && npFolder.exists()) {
                collectJavaFiles(npFolder, projectJavaFiles);
            }

            File activeFileOnDisk = (currentFileIndex != -1 && currentFileIndex < openFiles.size()) ? openFiles.get(currentFileIndex) : null;

            for (File f : projectJavaFiles) {
                if (activeFileOnDisk != null && f.getAbsolutePath().equals(activeFileOnDisk.getAbsolutePath())) {
                    continue; // Active source code already saved above
                }

                String code = readFile(f);
                if (needsSwing(code)) {
                    code = swingTransform(code);
                    usesSwing = true;
                }
                code = desugarLambdas(code);
                String pkg = "";
                Matcher m = Pattern.compile("^\\s*package\\s+([a-zA-Z0-9_.]+)\\s*;", Pattern.MULTILINE).matcher(code);
                if (m.find()) {
                    String g = m.group(1);
                    if (g != null) {
                        pkg = g.trim();
                    }
                }

                File otherTargetDir = pkg.isEmpty() ? srcDir : new File(srcDir, pkg.replace('.', '/'));
                otherTargetDir.mkdirs();

                File destFile = new File(otherTargetDir, f.getName());
                if (!destFile.exists()) {
                    FileOutputStream os = new FileOutputStream(destFile);
                    os.write(code.getBytes());
                    os.close();
                }
            }

            final boolean swingUsed = usesSwing;
            File[] swingShim = null;
            if (swingUsed) {
                swingShim = ensureSwingShim(null);
                if (swingShim == null) {
                    final String why = swingShimError;
                    mainHandler_ui.post(() -> {
                        termStatus("Failed", R.color.term_error);
                        termAppend("\u2716 Swing support build failed\n" + why + "\n", R.color.term_error, false);
                        isProgramRunning = false;
                        hideKeyboardForTerminal();
                    });
                    return;
                }
            }

            // Only pass activeSrcFile to ECJ! ECJ resolves dependencies via -sourcepath srcDir
            List<String> ecjArgsList = new ArrayList<>();
            ecjArgsList.add("-1.8");
            ecjArgsList.add("-proc:none");
            ecjArgsList.add("-bootclasspath");
            ecjArgsList.add(androidJarFile.getAbsolutePath());
            ecjArgsList.add("-d");
            ecjArgsList.add(classesDir.getAbsolutePath());
            String ecjClasspath = ensureLambdaStub().getAbsolutePath();
            if (swingShim != null) ecjClasspath += File.pathSeparator + swingShim[0].getAbsolutePath();
            ecjArgsList.add("-classpath");
            ecjArgsList.add(ecjClasspath);
            ecjArgsList.add("-sourcepath");
            ecjArgsList.add(srcDir.getAbsolutePath());
            ecjArgsList.add(activeSrcFile.getAbsolutePath());

            String[] ecjArgs = ecjArgsList.toArray(new String[0]);

            StringWriter ecjOut = new StringWriter();
            StringWriter ecjErr = new StringWriter();
            Main ecjCompiler = new Main(new PrintWriter(ecjOut), new PrintWriter(ecjErr), false, null, null);

            boolean compileSuccess = ecjCompiler.compile(ecjArgs);
            if (!compileSuccess) {
                String rawError = ecjErr.toString();
                // Remove internal workspace paths from error messages
                final String errorMsg = unSwing(rawError).replaceAll("(?i)/data/(data|user/0)/com\\.example\\.npjava/files/workspace/src/", "")
                        .replaceAll("(?i)/data/(data|user/0)/com\\.example\\.npjava/files/workspace/", "");

                mainHandler_ui.post(() -> {
                    termStatus("Failed", R.color.term_error);
                    termAppend("\u2716 Compilation failed\n\n", R.color.term_error, true);
                    termAppendCompilerErrors(errorMsg);
                    isProgramRunning = false;
                    hideKeyboardForTerminal();
                });
                return;
            }

            // Determine target folder for .class files based on active .java file's location
            File targetClassBaseFolder = (npFolder != null) ? npFolder : getFilesDir();

            if (activeFileOnDisk != null && activeFileOnDisk.exists()) {
                File currentParent = activeFileOnDisk.getParentFile();
                if (currentParent != null) {
                    if (packageName.isEmpty()) {
                        targetClassBaseFolder = currentParent;
                    } else {
                        String pkgPath = packageName.replace('.', File.separatorChar);
                        String currentParentPath = currentParent.getAbsolutePath();
                        if (currentParentPath.endsWith(pkgPath) || currentParentPath.endsWith(packageName.replace('.', '/'))) {
                            String baseDirStr = currentParentPath.substring(0, currentParentPath.length() - pkgPath.length());
                            if (baseDirStr.endsWith(File.separator)) {
                                baseDirStr = baseDirStr.substring(0, baseDirStr.length() - 1);
                            }
                            targetClassBaseFolder = new File(baseDirStr);
                        } else {
                            targetClassBaseFolder = currentParent;
                        }
                    }
                }
            }

            // Copy generated .class files into target folder
            copyClassFilesToStorage(classesDir, targetClassBaseFolder);

            mainHandler_ui.post(() -> {
                updateTabs();
                refreshFileList();
            });

            mainHandler_ui.post(() -> termAppend("\u203A Dexing classes\u2026\n", R.color.term_muted, false));

            File dexFile = new File(workspace, "classes.dex");
            if (dexFile.exists()) {
                dexFile.delete();
            }
            Arguments dxArgs = new Arguments();
            dxArgs.outName = dexFile.getAbsolutePath();
            dxArgs.fileNames = new String[]{classesDir.getAbsolutePath()};
            dxArgs.strictNameCheck = false;
            dxTargetApi26(dxArgs);

            int dxResult = com.android.dx.command.dexer.Main.run(dxArgs);
            if (dxResult != 0 || !dexFile.exists()) {
                throw new Exception("Dexing failed with code " + dxResult);
            }

            dexFile.setReadOnly();

            mainHandler_ui.post(() -> {
                if (dialogTerminalView != null) {
                    isProgramRunning = true;
                    dialogTerminalView.setShowSoftInputOnFocus(true);
                    termStatus("Running", R.color.term_success);
                    termAppend("\u203A Running\n", R.color.term_muted, false);
                    termAppend("\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\n", R.color.np_border, false);
                }
            });

            String dexPath = dexFile.getAbsolutePath();
            if (swingShim != null) dexPath = dexPath + File.pathSeparator + swingShim[1].getAbsolutePath();
            DexClassLoader classLoader = new DexClassLoader(
                    dexPath,
                    workspace.getAbsolutePath(),
                    null,
                    getClassLoader()
            );

            // Applet support: no main() needed. A tiny appletviewer (npx.applet.AppletRunner) hosts the applet.
            String[] mainArgs = new String[]{};
            boolean isApplet = false;
            if (swingUsed && !sourceCode.contains("static void main")) {
                Matcher am = Pattern.compile("\\bclass\\s+([A-Za-z0-9_]+)\\s+extends\\s+(?:npx\\.applet\\.|npx\\.swing\\.)?J?Applet\\b").matcher(sourceCode);
                if (am.find()) {
                    int aw = 400, ah = 300;
                    List<String> aargs = new ArrayList<>();
                    Matcher tag = Pattern.compile("(?is)<applet\\b([^>]*)>(.*?)</applet>").matcher(sourceCode);
                    if (tag.find()) {
                        Matcher wm = Pattern.compile("(?i)\\bwidth\\s*=\\s*[\"']?(\\d+)").matcher(tag.group(1));
                        if (wm.find()) aw = Integer.parseInt(wm.group(1));
                        Matcher hm = Pattern.compile("(?i)\\bheight\\s*=\\s*[\"']?(\\d+)").matcher(tag.group(1));
                        if (hm.find()) ah = Integer.parseInt(hm.group(1));
                        Matcher pm = Pattern.compile("(?is)<param\\s+name\\s*=\\s*[\"']?([^\"'\\s>]+)[\"']?\\s+value\\s*=\\s*[\"']?([^\"'>]*?)[\"']?\\s*/?>").matcher(tag.group(2));
                        while (pm.find()) aargs.add(pm.group(1) + "=" + pm.group(2).trim());
                    }
                    String appletFull = packageName.isEmpty() ? am.group(1) : packageName + "." + am.group(1);
                    List<String> all = new ArrayList<>();
                    all.add(appletFull);
                    all.add(String.valueOf(aw));
                    all.add(String.valueOf(ah));
                    all.addAll(aargs);
                    mainArgs = all.toArray(new String[0]);
                    isApplet = true;
                }
            }

            Class<?> userClass = null;
            Method mainMethod = null;

            try {
                if (isApplet) {
                    userClass = classLoader.loadClass("npx.applet.AppletRunner");
                    mainMethod = userClass.getMethod("main", String[].class);
                } else {
                    userClass = classLoader.loadClass(fullClassName);
                    mainMethod = userClass.getMethod("main", String[].class);
                }
            } catch (NoSuchMethodException | ClassNotFoundException e) {
                // Search for main method in all generated class files recursively
                List<File> classFiles = new ArrayList<>();
                findClassFiles(classesDir, classFiles);
                for (File classFile : classFiles) {
                    String relPath = classFile.getAbsolutePath().substring(classesDir.getAbsolutePath().length() + 1);
                    String fqcn = relPath.replace(File.separatorChar, '.').replace(".class", "");
                    try {
                        Class<?> cls = classLoader.loadClass(fqcn);
                        Method m = cls.getMethod("main", String[].class);
                        if (java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                            userClass = cls;
                            mainMethod = m;
                            break;
                        }
                    } catch (Exception ignored) {}
                }
            }

            if (mainMethod == null) {
                // Last ditch effort: search for any method named main in fullClassName
                try {
                    userClass = classLoader.loadClass(fullClassName);
                    mainMethod = userClass.getDeclaredMethod("main", String[].class);
                } catch (Exception ignored) {}
            }

            if (mainMethod != null) {
                mainMethod.setAccessible(true);
            } else {
                final String targetClass = fullClassName;
                mainHandler_ui.post(() -> {
                    termStatus("Failed", R.color.term_error);
                    termAppend("\u2716 Main method not found in class " + targetClass + "\n", R.color.term_error, true);
                    isProgramRunning = false;
                    hideKeyboardForTerminal();
                });
                return;
            }

            InputStream originalIn = System.in;
            PrintStream originalOut = System.out;
            PrintStream originalErr = System.err;

            pipedOutputStream = new PipedOutputStream();
            PipedInputStream pis = new PipedInputStream(pipedOutputStream);

            InputStream customIn = new InputStream() {
                private void notifyInputNeeded() {
                    if (isProgramRunning) {
                        try {
                            if (pis.available() == 0) {
                                mainHandler_ui.post(() -> showKeyboardForTerminal());
                            }
                        } catch (IOException ignored) {}
                    }
                }

                @Override
                public int read() throws IOException {
                    notifyInputNeeded();
                    return pis.read();
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    notifyInputNeeded();
                    return pis.read(b, off, len);
                }

                @Override
                public int available() throws IOException {
                    return pis.available();
                }

                @Override
                public void close() throws IOException {
                    pis.close();
                }
            };

            final boolean[] crashed = {false};
            final PrintStream ps = new PrintStream(termStream(R.color.term_text), true);
            final PrintStream pe = new PrintStream(termStream(R.color.term_error), true);
            final java.util.concurrent.atomic.AtomicBoolean finished = new java.util.concurrent.atomic.AtomicBoolean(false);

            final Thread.UncaughtExceptionHandler oldHandler = Thread.getDefaultUncaughtExceptionHandler();

            // Runs when the program (and all of its Swing windows, if any) has finished
            final Runnable finishRun = new Runnable() {
                @Override
                public void run() {
                    if (!finished.compareAndSet(false, true)) return;
                    System.setIn(originalIn);
                    System.setOut(originalOut);
                    System.setErr(originalErr);
                    Thread.setDefaultUncaughtExceptionHandler(oldHandler);
                    if (pipedOutputStream != null) {
                        try { pipedOutputStream.close(); } catch (IOException ignored) {}
                        pipedOutputStream = null;
                    }
                    mainHandler_ui.post(() -> {
                        if (crashed[0]) {
                            termStatus("Crashed", R.color.term_error);
                            termAppend("\nProcess exited with an error\n", R.color.term_error, true);
                        } else {
                            termStatus("Finished", R.color.term_success);
                            termAppend("\nProcess Complete\n", R.color.term_success, true);
                        }
                        isProgramRunning = false;
                        hideKeyboardForTerminal();
                    });
                }
            };

            boolean swingReady = false;
            Class<?> rtClass = null;

            try {
                System.setIn(customIn);
                System.setOut(ps);
                System.setErr(pe);
                Thread.currentThread().setName("main");
                // Like a real JVM: an exception in a thread prints a trace but does not kill the app
                Thread.setDefaultUncaughtExceptionHandler((thr, exc) -> {
                    if (exc.getClass().getName().equals("npx.awt.Rt$ExitSignal")) return;
                    System.err.print("Exception in thread \"" + thr.getName() + "\" ");
                    exc.printStackTrace();
                });
                if (swingUsed) {
                    rtClass = classLoader.loadClass("npx.awt.Rt");
                    rtClass.getMethod("init", android.app.Activity.class, Runnable.class)
                            .invoke(null, MainActivity.this, finishRun);
                    swingReady = true;
                }
                mainMethod.invoke(null, (Object) mainArgs);
                ps.flush();
            } catch (Throwable e) {
                Throwable cause = (e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null) ? e.getCause() : e;
                // System.exit() inside the program unwinds with Rt.ExitSignal - that is not a crash
                if (!cause.getClass().getName().equals("npx.awt.Rt$ExitSignal")) {
                    crashed[0] = true;
                    StringWriter sw = new StringWriter();
                    cause.printStackTrace(new PrintWriter(sw));
                    String trace = sw.toString();
                    int cut = trace.indexOf("\tat java.lang.reflect.Method.invoke");
                    if (cut > 0) trace = trace.substring(0, cut);

                    final String shown = unSwing(trace).trim();
                    mainHandler_ui.post(() -> termAppend("\n" + shown + "\n", R.color.term_error, false));
                }
            }

            if (swingReady) {
                // main() returned; wait for the Swing windows to close (Rt calls finishRun when idle)
                try {
                    // Like a JVM: wait for all (non-daemon) threads the program started
                    try { classLoader.loadClass("npx.lang.NThread").getMethod("awaitAll").invoke(null); } catch (Throwable ignored) {}
                    rtClass.getMethod("mainDone").invoke(null);
                    if (!finished.get()) {
                        mainHandler_ui.post(() -> {
                            if (!finished.get()) {
                                termStatus("GUI Running", R.color.term_success);
                                termAppend("\n\u203A main() finished - GUI window is open\n", R.color.term_muted, false);
                            }
                        });
                    }
                } catch (Throwable t) {
                    finishRun.run();
                }
            } else {
                finishRun.run();
            }

        } catch (Exception e) {
            mainHandler_ui.post(() -> {
                termStatus("Failed", R.color.term_error);
                termAppend("\n\u2716 System error\n" + e.toString() + "\n", R.color.term_error, false);
                isProgramRunning = false;
                hideKeyboardForTerminal();
            });
        }
    }
}
