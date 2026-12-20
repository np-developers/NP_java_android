# NP Java – Database feature: testing flow

Do the phases **in order**. After each phase, send me the result (what to send is written at the end of every phase).
If a phase fails badly, stop and send the result before going on – later phases depend on earlier ones.

| Phase | What | Where | Time |
|---|---|---|---|
| 0 | Build and launch | Android Studio | 5 min |
| 1 | JDBC self-test program (≈230 checks) | inside the NP Java app | 3 min |
| 2 | Database Manager screen checklist | on the phone | 40 min |
| 3 | Automated tests | Android Studio / terminal | 10 min |
| 4 | "Try to break it" round | on the phone | 10 min |

---

## Phase 0 – Build and launch

1. Open the project, **Build → Clean Project**, then **Build → Rebuild Project**.
2. Install on a real phone (an Android 8/9/10 phone is the most valuable, plus a new one if you have it).
3. Open the app. Open the side menu. You must see the **database icon first, then the folder icon, then the "i" icon** in the header.

**Expected:** build has no errors, app opens, icon is there.
**Send me:** build errors (full text) if any, Android version and phone model.

---

## Phase 1 – JDBC self-test (inside the app)

1. In NP Java create a new file named **`Main.java`**.
2. Paste the complete content of `tests/Main.java` (from this folder).
3. Press Run. It takes roughly 10–60 seconds (it inserts 30 000 rows and runs a 4-thread test).
4. Scroll to the very bottom.

**Expected last lines:**

```
================ SUMMARY ================
passed: NNN   failed: 0   time: NNNN ms
RESULT: ALL TESTS PASSED
```

Lines starting with `INFO` are measurements (SQLite version, insert speed). They are not pass/fail.

**Send me:** the whole SUMMARY block, plus every line that starts with `FAIL`, plus all `INFO` lines.
If the app crashed or froze, send the last lines you saw and what you did.

**After it finishes:** open the side menu → database icon. You should now see `np_selftest.db`.
Keep it, Phase 2 uses it. (The self-test also created a folder `np_sub` inside `Databases` – that is expected.)

---

## Phase 2 – Database Manager checklist

Tick each line. Write `OK`, or `FAIL + what you saw` next to it. Copy this list into a message and fill it in.

### 2A. Entry points
- [ ] 1. Side menu → database icon opens the **Databases** screen; the side menu closes.
- [ ] 2. While long-pressing a file in the tree (selection mode) the database icon is hidden, like the folder icon.
- [ ] 3. Database list shows `np_selftest.db` with a size and date. Top line shows the folder path.
- [ ] 4. "i" button (top right) opens the JDBC help; **Copy example** works (paste it somewhere to check).
- [ ] 5. System back button on the Databases screen returns to the editor.

### 2B. Create / rename / delete database
- [ ] 6. `+` → type `school` → Create. Opens straight into the new database (empty "No tables yet").
- [ ] 7. Back → `school.db` is in the list.
- [ ] 8. `+` → name `school` again → error "already exists" and the dialog **stays open**.
- [ ] 9. `+` → name `bad/name` → error about allowed characters. Name `   ` (spaces) → error. Name with 61+ characters → error.
- [ ] 10. `+` → name `my db 2.sqlite` → created (spaces and `.sqlite` are accepted, `.db` is not appended twice).
- [ ] 11. ⋮ → **Rename** `my db 2.sqlite` → `renamed` → list now shows `renamed.db`.
- [ ] 12. ⋮ → **Share** → Android share sheet appears.
- [ ] 13. ⋮ → **Delete** `renamed.db` → confirm dialog → it disappears. Cancel on the confirm dialog keeps it.
- [ ] 14. In the file tree open folder `Databases`: you see `school.db` and `np_selftest.db`. **Tap `school.db` in the tree → Database Manager opens (editor does NOT open).**
- [ ] 15. The `.db` files in the tree have the database icon.

### 2C. Tables
Open `school.db`.
- [ ] 16. Header shows the file name and `size · SQLite x.y.z`.
- [ ] 17. Tables tab → `+` → name `student`. The first column row is `id INTEGER`, PK and AI switched on.
  Add columns: `name TEXT` + NOT NULL, `age INTEGER` + default `18`, `email TEXT` + UNIQUE, `city TEXT` + default `Surat`. Create.
  **Expected:** table appears, `0 rows · 5 columns`.
- [ ] 18. Create table with an **empty table name** → inline red error, dialog stays open.
- [ ] 19. Create table with two columns both named `a` → "Duplicate column name".
- [ ] 20. In the Create-table dialog switch **AI** on for a `TEXT` column → its type changes to `INTEGER` and **PK** switches on by itself. Then change that column's type to `TEXT` → **AI** switches off.
- [ ] 21. Create `enrol` with `sid INTEGER` PK and `cid INTEGER` PK (two PKs), `grade TEXT`. Works (composite key). Open Structure tab later and check both columns show PRIMARY KEY.
- [ ] 22. Create table named `student` again → error "already exists", dialog stays open.
- [ ] 23. Table card ⋮ → **Rename** `enrol` → `enrolment`. ⋮ → **Empty table** (confirm). ⋮ → **Drop table** (confirm) → gone.

### 2D. SQL tab
Switch to **SQL**. Run each block and check.
- [ ] 24. `SELECT 1 AS one, 'two' AS two, 3.5 AS three, NULL AS four;` → green "1 row", grid with the NULL shown dimmed/italic.
- [ ] 25. Run:
  ```sql
  INSERT INTO student (name, age, email) VALUES ('Asha', 20, 'a@x.com');
  INSERT INTO student (name) VALUES ('Bob');
  INSERT INTO student (name, email) VALUES ('Cara', 'c@x.com');
  SELECT * FROM student;
  ```
  → four result blocks (1/4 … 4/4), inserts say "1 row affected", the select shows 3 rows and Bob has age 18 and city Surat.
- [ ] 26. `INSERT INTO student (name, email) VALUES ('Dup', 'a@x.com');` → **red** "UNIQUE constraint failed". Nothing else breaks.
- [ ] 27. Run two statements where the first fails:
  `SELEC 1; SELECT 2;` → red error on 1/2, then text "Stopped: 1 statement(s) were not run."
- [ ] 28. `SELECT 1/0, 'a' || NULL, length('નમસ્તે');` → `NULL, NULL, 6`.
- [ ] 29. Select only the text `SELECT 2` inside a longer script (long-press → select) → Run → only that part runs.
- [ ] 30. Snippet chips (SELECT / INSERT / …) insert a template using your first table's name.
- [ ] 31. **History** lists what you ran; tapping an entry puts it in the editor; **Clear all** empties it.
- [ ] 32. Transaction: run `BEGIN; INSERT INTO student (name) VALUES ('Temp'); ROLLBACK; SELECT COUNT(*) FROM student;` → 3.
- [ ] 33. Savepoint: run
  `BEGIN; INSERT INTO student (name) VALUES ('T1'); SAVEPOINT s; INSERT INTO student (name) VALUES ('T2'); ROLLBACK TO s; COMMIT; SELECT name FROM student;`
  → T1 exists, T2 does not. (Then delete T1: `DELETE FROM student WHERE name='T1';`)
- [ ] 34. Trigger + view:
  ```sql
  CREATE TABLE log (msg TEXT);
  CREATE TRIGGER trg AFTER INSERT ON student BEGIN INSERT INTO log VALUES ('added ' || NEW.name); END;
  INSERT INTO student (name) VALUES ('Eve');
  CREATE VIEW adults AS SELECT name, age FROM student WHERE age >= 18;
  SELECT * FROM log;
  ```
  → `log` contains `added Eve`; the trigger was **not** cut in half at its inner `;`.
- [ ] 35. `PRAGMA foreign_keys = ON;` → green "Done". `PRAGMA table_info(student);` → grid with 5 rows.
- [ ] 36. Type a statement, switch to the **Tables** tab and back to **SQL** → your text is still there.
- [ ] 37. Switch to Tables tab → the new tables `log` and view `adults` appear (view has a VIEW label).

### 2E. Table data
Generate rows: in SQL tab run
```sql
CREATE TABLE nums (n INTEGER PRIMARY KEY, label TEXT, grp INTEGER);
INSERT INTO nums WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x+1 FROM c WHERE x<120) SELECT x, 'row '||x, x%5 FROM c;
```
Open table `nums` from the Tables tab.
- [ ] 38. Data tab shows rows 1–50, bottom shows `1–50 of 120`, ◀ is dimmed. ▶ → `51–100 of 120`, ▶ → `101–120 of 120`, ▶ now dimmed.
- [ ] 39. Tap header `n` → sorted ▲; tap again → ▼ (first row is 120); tap again → arrow gone, original order.
- [ ] 40. Filter box: `grp = 3` → Go (keyboard search key also works) → `1–24 of 24`. Clear the box + Go → all rows again.
- [ ] 41. Filter `this is not sql` → red SQL error text instead of the grid, app does not crash. Fix the filter → works again.
- [ ] 42. Horizontal scroll works when columns are wide; header stays at top while scrolling down.
- [ ] 43. FAB `+` → Insert form: `n` hint says "auto", leave it empty, `label` = `new row`, `grp` = `9` → Insert. Jumps to the last page and the row is there with `n = 121`.
- [ ] 44. Tap a row → Edit form shows current values. Change `label`, Save → grid updates. Tap the same row, Save without changing anything → "No changes".
- [ ] 45. Edit a row, tick **NULL** for `label` → Save → cell shows dimmed NULL. Edit again, untick NULL, type text → Save → text back.
- [ ] 46. Edit a row, set `n` to `1` (already exists) → red "UNIQUE/PRIMARY KEY" error inside the form, form stays open.
- [ ] 47. Edit form → **Delete** → confirm → row gone, count drops by one. Delete the only row of the last page → app moves to the previous page (no empty page).
- [ ] 48. Open `student`: insert a row with `name` empty → red NOT NULL error inside the form. The `age` field only accepts digits (number keyboard).
- [ ] 49. Open the view `adults` → data visible, **no `+` button**, tapping rows does nothing.
- [ ] 50. Header ⋮ → **Empty table** on `nums` → `0 rows`, message "Tap + to insert the first row". Insert one row with `n` empty → `n = 1`.

### 2F. Structure
Open `student` → **Structure** tab.
- [ ] 51. Columns list shows PRIMARY KEY, NOT NULL, DEFAULT chips correctly. `email` has an AUTO index listed (`sqlite_autoindex…`) which cannot be dropped (tap does nothing).
- [ ] 52. **+ Add column**: `phone TEXT` → added. **+ Add column** `level` TEXT + NOT NULL **without** default → error text about default. With default `A` → added and existing rows show `A` in Data tab.
- [ ] 53. Tap column `phone` → **Edit column** dialog opens (name, type, PK / AI / NOT NULL / UNIQUE, default, CHECK, References). Change the name to `mobile` and the type to `VARCHAR(15)` → Save → the card shows the new name and type, Data tab still works.
- [ ] 54. Tap `mobile` → **Drop** (left button of the dialog) → confirm → gone; other columns and all rows still there.
- [ ] 55. Tap the PRIMARY KEY column `id` → Drop → error "Cannot drop a PRIMARY KEY column".
- [ ] 56. **+ Create index**: tick `name` and `age`, tick UNIQUE, leave the name empty → created with an auto name like `idx_student_name_age`. It appears under Indexes with a UNIQUE label.
- [ ] 57. Tap that index → confirm → dropped.
- [ ] 58. Create a foreign key by SQL (`CREATE TABLE enrol2 (id INTEGER PRIMARY KEY, sid INTEGER REFERENCES student(id) ON DELETE CASCADE);`) → open `enrol2` → Structure shows **Foreign keys** `sid → student(id)`.
- [ ] 59. The **SQL** section at the bottom shows the CREATE statement and its text is selectable.
- [ ] 60. Header ⋮ → **Rename table** from inside the table screen → header shows the new name.
- [ ] 61. Header ⋮ → **Drop table** from inside the table screen → returns to the table list, table is gone.

### 2G. Phone behaviour
- [ ] 62. Rotate the phone on every screen (list, tables, SQL tab with text, data grid) → nothing crashes, nothing resets unexpectedly.
- [ ] 63. Open the keyboard in the SQL tab and in the Insert form → the Run button / form fields are not hidden behind the keyboard.
- [ ] 64. Switch app theme to light, then dark (existing toggle in the app) → text is readable on every screen and in every dialog.
- [ ] 65. Back button: table → tables list → databases list → editor. Every step goes exactly one level up.
- [ ] 66. With a dialog open press back → dialog closes, screen stays.
- [ ] 67. Gesture navigation: swipe back works the same as the back button.
- [ ] 68. Status bar and navigation bar do not cover the header or the `+` button.

### 2H. Large data (performance)
In the SQL tab of `school.db`:
```sql
CREATE TABLE big (id INTEGER PRIMARY KEY, txt TEXT);
INSERT INTO big WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x+1 FROM c WHERE x<100000) SELECT x, 'item number '||x FROM c;
```
- [ ] 69. Insert finishes in a few seconds, UI stays responsive, shows "100000 rows affected".
- [ ] 70. `SELECT * FROM big;` → shows "(first 500)" note, no freeze.
- [ ] 71. Open `big` in Data tab → `1–50 of 100000`; ▶ works instantly; sort by `txt` descending is not much slower than a second or two.
- [ ] 72. Filter `id > 99990` → 10 rows.
- [ ] 73. Tables tab shows `100000 rows` for `big`.
- [ ] 74. Drop `big` → quick, file size in the header shrinks after VACUUM (`VACUUM;` in SQL tab).

### 2I. JDBC ⇄ Manager together
- [ ] 75. Create a new file `Main.java` (replace the self-test; keep a copy of it) with this program and run it. The table `student` must exist in `school.db` (from step 17):
  ```java
  import java.sql.*;
  public class Main {
      public static void main(String[] a) throws Exception {
          try (Connection c = DriverManager.getConnection("jdbc:sqlite:school.db");
               Statement s = c.createStatement()) {
              s.executeUpdate("INSERT INTO student (name, age) VALUES ('FromJava', 30)");
              ResultSet r = s.executeQuery("SELECT COUNT(*) FROM student");
              r.next();
              System.out.println("students: " + r.getInt(1));
          }
      }
  }
  ```
  Output prints the count. Open `student` in the manager → row `FromJava` is there.
- [ ] 76. In the manager insert a row, run the Java program again → count increased by one.
- [ ] 77. Keep the manager open on `student`, run the Java program, go back to the manager and tap the refresh icon → new row visible.
- [ ] 78. Program with a SQL mistake (`s.executeUpdate("INSERT INTO nope VALUES (1)")`) → terminal shows `java.sql.SQLException: no such table: nope` and the app does not crash.
- [ ] 79. Database header → copy icon → paste → text is `jdbc:sqlite:school.db`.

**Send me:** the ticked list with `FAIL` details, and a screenshot for anything that looks wrong.

### 2J. New in this version: custom menus, android_metadata, DUAL, full column editing
- [ ] J1. Every three-dot button (database cards, table cards, table header) opens the **rounded card menu with icons**, like the file tree menu – not the plain Android dropdown. Delete / Drop entries are red. The menu does not go off-screen near the bottom of the phone.
- [ ] J2. In the column editor tap the **type** button → same card style menu. **Custom…** → type `DECIMAL(10,2)` → OK → the button shows it, and after Save the column really has that type.
- [ ] J3. Create a brand-new database, SQL tab: `SELECT name FROM sqlite_master;` → **no rows** (no `android_metadata`). Tables tab is empty.
- [ ] J4. Open `np_selftest.db` (or any old database) → Tables tab does **not** list `android_metadata`.
- [ ] J5. DUAL: `SELECT 'X' AS a FROM dual;`, `SELECT sqlite_version(), datetime('now') FROM dual;`, `SELECT * FROM DUAL;` all work (the last one returns column `dummy` = `X`). The **DUAL** snippet chip works. `dual` is not listed in the Tables tab, and `SELECT name FROM sqlite_master WHERE name='dual';` returns no rows.
- [ ] J6. Open `student` → Structure → tap `age` → type **REAL**, tick **NOT NULL**, default `18`, CHECK `age >= 0` → Save. The card shows REAL / NOT NULL / DEFAULT 18, a **Table constraints** section shows `CHECK (age >= 0)`, and rows that had NULL age now show 18.
- [ ] J7. Data tab → insert a row with `age` = `-5` → red CHECK error inside the form. `age` = `5` works.
- [ ] J8. Tap `email` → untick UNIQUE → Save → the UNIQUE chip disappears. Tick it again → Save → it is back (duplicate emails are rejected again).
- [ ] J9. Primary key change: tap `id` → untick PK (AI switches off) → Save; tap `name` → tick PK → Save. Chips move to `name`, rows are kept.
- [ ] J10. **+ Add column** `code TEXT`, tick UNIQUE, CHECK `length(code) <= 5` → Save → column exists. In the SQL tab `UPDATE student SET code = 'toolongvalue';` → red CHECK error.
- [ ] J11. Foreign key: tap a column → **References** → pick a table, then a column, ON DELETE `CASCADE` → Save → card shows `→ table(column)` and the **Foreign keys** section lists it. Set References back to **None** → Save → it disappears.
- [ ] J12. Tap a line in **Table constraints** → confirm → it disappears; a row that violated it can now be inserted.
- [ ] J13. Make a column NOT NULL while it contains NULLs and **no default** → red error inside the dialog; press Cancel → structure is exactly as before (nothing changed, no extra table in the Tables tab).
- [ ] J14. Rename a column that is used inside a CHECK → the CHECK text in Table constraints now shows the new name.
- [ ] J15. Drop a column that is part of a multi-column UNIQUE → refused with "Remove that constraint first". Remove the constraint, then drop works.
- [ ] J16. SQL tab: `PRAGMA foreign_keys = ON;` then edit a column of a **parent** table that has child rows with ON DELETE CASCADE → after saving, all child rows are still there.
- [ ] J17. Table with a **view** on it: edit a column → works, the view still exists in the Tables tab.
- [ ] J18. A column declared `COLLATE NOCASE` (create it in SQL tab) keeps NOCASE after you edit another column: `SELECT sql FROM sqlite_master WHERE name='yourtable';` still shows `COLLATE NOCASE`.


---

## Phase 3 – Automated tests (Android Studio)

### 3A. Unit tests (no phone needed, 2 seconds)
```
./gradlew testDebugUnitTest
```
Expected: `BUILD SUCCESSFUL`, 19 tests in `SqlUtilTest`.
Report: `app/build/reports/tests/testDebugUnitTest/index.html`.

### 3B. Instrumented tests (phone connected, USB debugging on)
```
./gradlew connectedDebugAndroidTest
```
or in Android Studio right-click `DbEngineInstrumentedTest` → *Run*.
It covers: tables, rows, WITHOUT ROWID, composite keys, views, blobs, paging, the SQL console, transactions and
savepoints, column add/rename/drop, the **forced rebuild fallback** (for old SQLite versions), indexes, foreign keys,
JDBC ⇄ manager sharing one file, a 20 000 row stress test, delete/recreate of the file.

Expected: all green. One test prints a line like `renameColumn rebuilt=false, dropColumn rebuilt=true, sqlite=3.32.2`
(open **Logcat**, filter `System.out`) – send me that line, it tells which code path your phone uses.

Report: `app/build/reports/androidTests/connected/debug/index.html`.

**Send me:** the pass/fail count, and for each failing test its name + the red message.

---

## Phase 4 – Try to break it

- [ ] 80. Start a long insert in the SQL tab (the 100 000 row one) and immediately press back / switch app. Return later → no crash; database is not corrupted (`PRAGMA integrity_check;` returns `ok`).
- [ ] 81. Force-stop the app while it is running the 100 000 row insert, reopen → `PRAGMA integrity_check;` returns `ok`; the table is either complete or empty, never half.
- [ ] 82. Table and column names with spaces, quotes, Gujarati/Hindi text, emoji and SQL keywords (`select`, `order`) – create, insert, edit, delete, rename.
- [ ] 83. Paste a 50 000-character text into one cell via the Insert form → saved; grid shows it truncated with "…"; Edit form still opens.
- [ ] 84. Run the Java self-test (Phase 1) **twice in a row** → both runs pass (it cleans up after itself).
- [ ] 85. Run the Java self-test while the manager is open on `np_selftest.db`, tapping refresh during the run → no crash, no "database is locked" crash dialog (an error toast is acceptable).
- [ ] 86. Revoke "All files access" for the app (Settings → Apps → NP Java), reopen the Databases screen → yellow card says databases are kept inside the app. Grant it again → your databases are back.
- [ ] 87. Copy any `.db` file from another source into `Storage/NPjava/Databases`, refresh the list → it opens. Put a **non-SQLite** file renamed to `fake.db` there → opening it shows an error message and the app does not crash.
- [ ] 88. Delete a database while a Java program has it open (do not close the connection in the program) → no crash.
- [ ] 89. Open 3 different databases one after the other quickly (back, open, back, open) → always the right tables are shown.

---

## How to report

Send one message with:

```
Phase 0: OK / problem …
Phase 1: <SUMMARY block> + FAIL lines + INFO lines
Phase 2: <checklist with OK/FAIL>
Phase 3A: x passed / y failed
Phase 3B: x passed / y failed (+ failing names) + the "rebuilt=" line
Phase 4: OK / problem …
Device: <model>, Android <version>
```

Anything that *crashes* is more urgent than anything that merely looks wrong: please send the Logcat lines starting at
`FATAL EXCEPTION` for crashes (Logcat filter: `package:com.example.npjava level:error`).
