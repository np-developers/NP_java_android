package com.example.npjava;

import android.app.Application;
import android.content.Context;

import androidx.appcompat.app.AppCompatDelegate;

import com.example.npjava.jdbc.SqliteJdbcDriver;

public class NpApplication extends Application {
    public static final String PREFS = "np_prefs";
    public static final String KEY_DARK = "dark_mode";

    @Override
    public void onCreate() {
        super.onCreate();
        boolean dark = getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DARK, true);
        AppCompatDelegate.setDefaultNightMode(dark ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);

        // SQLite JDBC support for programs run from the editor: jdbc:sqlite:<name>.db
        DbPaths.init(this);
        SqliteJdbcDriver.register();
    }
}
