package org.openleaf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.JsonWriter;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.openleaf.reader.core.DisplayReplacements;
import org.openleaf.reader.core.DisplayReplacements.Rule;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Reader-local rule editor and SAF bridge. Only rule documents and preferences are written. */
final class ReaderReplacementRules {
    private static final int IMPORT_BOOK = 18440;
    private static final int EXPORT_BOOK = 18442;
    private static final int MAX_DOCUMENT_BYTES = 256 * 1024;
    private static final String GLOBAL_KEY = "global";
    private static final String MENU_KEY = "showInMenu";
    private static final String STATE_KEY = "readerReplacementDraft";
    private static final String MIME = "application/json";

    private final Activity activity;
    private final SharedPreferences preferences;
    private final String bookKey;
    private final Runnable onChanged;
    private String cachedBook, cachedGlobal;
    private List<Rule> cachedRules = Collections.emptyList();
    private Draft draft;
    private AlertDialog dialog;
    private LinearLayout ruleRows;
    private Button confirm;
    private int pending;

    ReaderReplacementRules(Activity activity, String bookId, Runnable onChanged) {
        this.activity = activity;
        this.onChanged = onChanged;
        preferences = activity.getSharedPreferences("readerDisplayReplacements", Activity.MODE_PRIVATE);
        bookKey = "book:" + bookId;
    }

    boolean showInMenu() { return preferences.getBoolean(MENU_KEY, true); }

    List<Rule> rules() {
        String global = preferences.getString(GLOBAL_KEY, "");
        String book = preferences.getString(bookKey, "");
        if (!global.equals(cachedGlobal) || !book.equals(cachedBook)) {
            List<Rule> rules = new ArrayList<>(readSaved(global));
            rules.addAll(readSaved(book));
            cachedRules = Collections.unmodifiableList(rules);
            cachedGlobal = global;
            cachedBook = book;
        }
        return cachedRules;
    }

    void show() {
        if (dialog != null || activity.isFinishing() || activity.isDestroyed()) return;
        if (draft == null) draft = new Draft();
        LinearLayout panel = Ui.column(activity);
        Ui.pad(panel, 18);
        TextView scopeNote = new TextView(activity);
        scopeNote.setText("仅显示 · 本地 TXT / Markdown · 全部规则先于本书规则");
        panel.addView(scopeNote);
        RadioGroup scopes = new RadioGroup(activity);
        scopes.setOrientation(RadioGroup.HORIZONTAL);
        int bookId = View.generateViewId(), globalId = View.generateViewId();
        addScope(scopes, bookId, "这本书");
        addScope(scopes, globalId, "全部");
        scopes.check(draft.global ? globalId : bookId);
        scopes.setOnCheckedChangeListener((group, checked) -> {
            if (pending == 0) {
                draft.global = checked == globalId;
                renderRows();
            } else {
                group.check(draft.global ? globalId : bookId);
            }
        });
        panel.addView(scopes);
        ruleRows = Ui.column(activity);
        panel.addView(ruleRows);
        panel.addView(button("新增规则", () -> editRule(-1)));
        CheckBox menu = new CheckBox(activity);
        menu.setText("在菜单里显示名字替换");
        menu.setChecked(draft.menu);
        menu.setOnCheckedChangeListener((view, checked) -> draft.menu = checked);
        panel.addView(menu);
        LinearLayout fileActions = Ui.row(activity);
        addAction(fileActions, "导入", () -> launch(false));
        addAction(fileActions, "导出", () -> launch(true));
        addAction(fileActions, "清空", this::confirmClear);
        panel.addView(fileActions);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(panel);
        dialog = new AlertDialog.Builder(activity).setTitle("名字替换").setView(scroll)
                .setNegativeButton("取消", null).setPositiveButton("确定", null).create();
        dialog.setOnDismissListener(ignored -> {
            dialog = null;
            confirm = null;
            ruleRows = null;
            if (pending == 0) draft = null;
        });
        dialog.show();
        confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        confirm.setOnClickListener(view -> commit());
        renderRows();
        updateBusy();
    }

    private void addScope(RadioGroup group, int id, String label) {
        RadioButton radio = new RadioButton(activity);
        radio.setId(id);
        radio.setText(label);
        group.addView(radio, new RadioGroup.LayoutParams(0, -2, 1));
    }

    private Button button(String label, Runnable action) {
        Button button = new Button(activity);
        button.setText(label);
        button.setOnClickListener(ignored -> action.run());
        return button;
    }

    private void addAction(LinearLayout row, String label, Runnable action) {
        row.addView(button(label, action), new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void renderRows() {
        if (ruleRows == null || draft == null) return;
        ruleRows.removeAllViews();
        List<Rule> rules = draft.selected();
        if (rules.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setText("暂无规则");
            Ui.pad(empty, 8);
            ruleRows.addView(empty);
        }
        for (int i = 0; i < rules.size(); i++) {
            final int index = i;
            Rule rule = rules.get(i);
            Button row = button((i + 1) + ". " + (rule.regex ? "[正则] " : "") + rule.find
                    + "  →  " + (rule.replace.isEmpty() ? "（删除）" : rule.replace), () -> editRule(index));
            row.setAllCaps(false);
            row.setMaxLines(2);
            row.setEllipsize(TextUtils.TruncateAt.END);
            ruleRows.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private AlertDialog editRule(int index) {
        if (pending != 0) return null;
        final List<Rule> rules = draft.selected();
        if (index < 0 && rules.size() >= DisplayReplacements.MAX_RULES) {
            toast("每个范围最多 " + DisplayReplacements.MAX_RULES + " 条规则");
            return null;
        }
        Rule rule = index < 0 ? null : rules.get(index);
        LinearLayout form = Ui.column(activity);
        Ui.pad(form, 20);
        EditText find = field("查找内容", rule == null ? "" : rule.find);
        EditText replace = field("替换为（留空则删除）", rule == null ? "" : rule.replace);
        CheckBox regex = new CheckBox(activity);
        regex.setText("使用正则表达式");
        regex.setChecked(rule != null && rule.regex);
        form.addView(find);
        form.addView(replace);
        form.addView(regex);
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(index < 0 ? "新增替换规则" : "编辑替换规则").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("确定", null);
        if (index >= 0) builder.setNeutralButton("删除", (d, which) -> {
            rules.remove(index);
            renderRows();
        });
        AlertDialog edit = builder.create();
        edit.show();
        edit.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(ignored -> {
            try {
                Rule updated = new Rule(find.getText().toString(), replace.getText().toString(), regex.isChecked());
                if (index < 0) rules.add(updated); else rules.set(index, updated);
                edit.dismiss();
                renderRows();
            } catch (IllegalArgumentException error) {
                find.setError(error.getMessage());
                find.requestFocus();
            }
        });
        return edit;
    }

    private EditText field(String hint, String value) {
        EditText edit = new EditText(activity);
        edit.setHint(hint);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setMaxLines(3);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(DisplayReplacements.MAX_FIELD)});
        edit.setText(value);
        return edit;
    }

    private void confirmClear() {
        if (pending != 0 || draft.selected().isEmpty()) return;
        new AlertDialog.Builder(activity).setTitle("清空替换规则")
                .setMessage(draft.global ? "清空「全部」的规则？" : "仅清空「这本书」的规则？")
                .setNegativeButton("取消", null).setPositiveButton("清空", (d, which) -> {
                    draft.selected().clear();
                    renderRows();
                }).show();
    }

    private void commit() {
        if (pending != 0) return;
        try {
            String book = encode(draft.book), global = encode(draft.all);
            SharedPreferences.Editor store = preferences.edit();
            if (!book.equals(draft.bookBefore)) store.putString(bookKey, book);
            if (!global.equals(draft.globalBefore)) store.putString(GLOBAL_KEY, global);
            if (draft.menu != draft.menuBefore) store.putBoolean(MENU_KEY, draft.menu);
            boolean changed = !book.equals(draft.bookBefore) || !global.equals(draft.globalBefore)
                    || draft.menu != draft.menuBefore;
            if (changed) store.apply();
            dialog.dismiss();
            if (changed) onChanged.run();
        } catch (IOException error) {
            toast("无法保存替换规则");
        }
    }

    private void launch(boolean export) {
        if (pending != 0) return;
        pending = (export ? EXPORT_BOOK : IMPORT_BOOK) + (draft.global ? 1 : 0);
        updateBusy();
        Intent intent = new Intent(export ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(export ? MIME : "*/*");
        if (export) intent.putExtra(Intent.EXTRA_TITLE, "openleaf-replacements-"
                + (draft.global ? "global" : "book") + ".json");
        try {
            activity.startActivityForResult(intent, pending);
        } catch (RuntimeException unavailable) {
            pending = 0;
            updateBusy();
            toast("没有可用的系统文件选择器");
        }
    }

    boolean onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode < IMPORT_BOOK || requestCode > EXPORT_BOOK + 1) return false;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            pending = 0;
            updateBusy();
            if (draft != null && dialog == null) show();
            return true;
        }
        final Uri uri = data.getData();
        final boolean global = (requestCode & 1) != 0;
        final boolean export = requestCode >= EXPORT_BOOK;
        if (draft == null) {
            if (export) {
                toast("导出草稿已丢失，请重新导出");
                return true;
            }
            draft = new Draft();
        }
        pending = requestCode;
        draft.global = global;
        final List<Rule> snapshot = export ? new ArrayList<>(draft.selected()) : Collections.emptyList();
        new Thread(() -> {
            List<Rule> imported = null;
            String problem = null;
            try {
                if (export) {
                    try (OutputStream stream = activity.getContentResolver().openOutputStream(uri, "wt")) {
                        if (stream == null) throw new IOException("无法打开文件");
                        stream.write(encode(snapshot).getBytes(StandardCharsets.UTF_8));
                    }
                } else {
                    try (InputStream stream = activity.getContentResolver().openInputStream(uri)) {
                        if (stream == null) throw new IOException("无法打开文件");
                        imported = decode(readDocument(stream));
                    }
                }
            } catch (IOException | RuntimeException error) {
                problem = export ? "导出失败" : "导入失败：文件无效、规则超限或无法读取";
            }
            final List<Rule> result = imported;
            final String failure = problem;
            activity.runOnUiThread(() -> finishFileAction(export, result, failure));
        }, "reader-rule-document").start();
        return true;
    }

    private void finishFileAction(boolean export, List<Rule> imported, String failure) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        pending = 0;
        updateBusy();
        if (dialog == null) show();
        if (failure != null) {
            toast(failure);
        } else if (export) {
            toast("已导出替换规则");
        } else {
            List<Rule> selected = draft.selected();
            new AlertDialog.Builder(activity).setTitle("导入替换规则")
                    .setMessage("用文件中的 " + imported.size() + " 条规则替换「"
                            + (draft.global ? "全部" : "这本书") + "」的当前规则？")
                    .setNegativeButton("取消", null).setPositiveButton("导入", (d, which) -> {
                        selected.clear();
                        selected.addAll(imported);
                        renderRows();
                    }).show();
        }
    }

    private void updateBusy() {
        if (dialog == null) return;
        boolean ready = pending == 0;
        dialog.setCancelable(ready);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(ready);
        confirm.setEnabled(ready);
    }

    void saveState(Bundle out) {
        if (draft == null || pending == 0) return;
        try {
            Bundle transfer = new Bundle();
            transfer.putString("book", encode(draft.book));
            transfer.putString("global", encode(draft.all));
            transfer.putString("bookBefore", draft.bookBefore);
            transfer.putString("globalBefore", draft.globalBefore);
            transfer.putBoolean("menu", draft.menu);
            transfer.putBoolean("menuBefore", draft.menuBefore);
            transfer.putBoolean("all", draft.global);
            out.putBundle(STATE_KEY, transfer);
        } catch (IOException ignored) {
            // The committed settings remain intact; an export without its draft is rejected.
        }
    }

    void restoreState(Bundle state) {
        Bundle transfer = state == null ? null : state.getBundle(STATE_KEY);
        if (transfer == null) return;
        draft = new Draft();
        draft.book = new ArrayList<>(readSaved(transfer.getString("book", "")));
        draft.all = new ArrayList<>(readSaved(transfer.getString("global", "")));
        draft.bookBefore = transfer.getString("bookBefore", draft.bookBefore);
        draft.globalBefore = transfer.getString("globalBefore", draft.globalBefore);
        draft.menuBefore = transfer.getBoolean("menuBefore", draft.menuBefore);
        draft.menu = transfer.getBoolean("menu", draft.menu);
        draft.global = transfer.getBoolean("all");
    }

    private void toast(String message) { Toast.makeText(activity, message, Toast.LENGTH_SHORT).show(); }

    private final class Draft {
        private List<Rule> book = new ArrayList<>(readSaved(preferences.getString(bookKey, "")));
        private List<Rule> all = new ArrayList<>(readSaved(preferences.getString(GLOBAL_KEY, "")));
        private String bookBefore = comparableEncoding(book);
        private String globalBefore = comparableEncoding(all);
        private boolean menuBefore = showInMenu();
        private boolean menu = menuBefore;
        private boolean global;
        private List<Rule> selected() { return global ? all : book; }
    }

    private static String comparableEncoding(List<Rule> rules) {
        try { return encode(rules); }
        catch (IOException impossible) { throw new IllegalStateException(impossible); }
    }

    private static List<Rule> readSaved(String document) {
        if (!document.isEmpty()) {
            try { return decode(document); }
            catch (IOException | RuntimeException ignored) { /* Corrupt settings do not prevent reading. */ }
        }
        return Collections.emptyList();
    }

    private static String encode(List<Rule> rules) throws IOException {
        StringWriter buffer = new StringWriter();
        try (JsonWriter writer = new JsonWriter(buffer)) {
            writer.beginObject().name("version").value(1).name("rules").beginArray();
            for (Rule rule : rules) {
                writer.beginObject().name("find").value(rule.find).name("replace").value(rule.replace)
                        .name("regex").value(rule.regex).endObject();
            }
            writer.endArray().endObject();
        }
        return buffer.toString();
    }

    private static List<Rule> decode(String document) throws IOException {
        List<Rule> rules = null;
        boolean version = false;
        try (JsonReader reader = new JsonReader(new StringReader(document))) {
            reader.beginObject();
            while (reader.hasNext()) {
                switch (reader.nextName()) {
                    case "version":
                        if (version || reader.peek() != JsonToken.NUMBER || !"1".equals(reader.nextString()))
                            throw new IOException("Unsupported rule document version");
                        version = true;
                        break;
                    case "rules":
                        if (rules != null) throw new IOException("Duplicate rules list");
                        rules = new ArrayList<>();
                        reader.beginArray();
                        while (reader.hasNext()) {
                            if (rules.size() == DisplayReplacements.MAX_RULES) throw new IOException("Too many rules");
                            rules.add(readRule(reader));
                        }
                        reader.endArray();
                        break;
                    default: throw new IOException("Unknown rule document field");
                }
            }
            reader.endObject();
            if (!version || rules == null || reader.peek() != JsonToken.END_DOCUMENT)
                throw new IOException("Incomplete rule document");
        }
        return rules;
    }

    private static Rule readRule(JsonReader reader) throws IOException {
        String find = null, replace = null;
        Boolean regex = null;
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            if (name.equals("find") && find == null && reader.peek() == JsonToken.STRING) find = reader.nextString();
            else if (name.equals("replace") && replace == null && reader.peek() == JsonToken.STRING) replace = reader.nextString();
            else if (name.equals("regex") && regex == null && reader.peek() == JsonToken.BOOLEAN) regex = reader.nextBoolean();
            else throw new IOException("Unexpected rule field");
        }
        reader.endObject();
        if (find == null || replace == null || regex == null) throw new IOException("Incomplete rule");
        return new Rule(find, replace, regex);
    }

    private static String readDocument(InputStream stream) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int count;
        while ((count = stream.read(chunk)) != -1) {
            if (bytes.size() + count > MAX_DOCUMENT_BYTES) throw new IOException("Rule document too large");
            bytes.write(chunk, 0, count);
        }
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
    }
}
