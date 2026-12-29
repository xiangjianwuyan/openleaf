package org.openleaf.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.UUID;

/** Runs the Android JSON parser and store against a fresh, isolated QA settings file. */
public final class ExtensionPackInstrumentation extends Instrumentation {
    private static final String V1 = "{\"schema\":1,\"id\":\"qa.text-audit\",\"name\":\"QA 文本体检\","
            + "\"description\":\"按行统计\",\"capability\":\"txt-report\",\"prefixes\":[\"第\"]}";

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context app = getTargetContext();
            require("org.openleaf.reader.localreaderqa".equals(app.getPackageName()), "QA package required");
            String name = "qa_extension_packs_" + UUID.randomUUID();
            SharedPreferences fixture = app.getSharedPreferences(name, Context.MODE_PRIVATE);
            Context isolated = new ContextWrapper(app) {
                @Override public SharedPreferences getSharedPreferences(String key, int mode) {
                    require("openleaf_extension_packs".equals(key), "unexpected settings access");
                    return fixture;
                }
            };
            try {
                verify(isolated, fixture);
            } finally {
                // Wait for the store's apply() writes before removing only this run's file.
                fixture.edit().clear().commit();
                require(app.deleteSharedPreferences(name), "fixture cleanup failed");
            }
            result.putString("stream", "PASS E-01/E-02 parser and store: v1, examples, report, strict rejection, preserved state\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("stream", "FAIL extension pack:\n" + android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void verify(Context isolated, SharedPreferences fixture) throws Exception {
        // Seed an existing installation independently of the current encoder.
        String legacy = new JSONArray().put(new JSONObject().put("manifest", V1)
                .put("source", "LOCAL").put("enabled", true)).toString();
        require(fixture.edit().putString("installed_v1", legacy).commit(), "fixture seed failed");
        ExtensionPackStore store = new ExtensionPackStore(isolated);
        require(store.get("qa.text-audit").enabled, "old v1 record must be enabled");
        ExtensionPackManifest local = ExtensionPackManifest.parse(ExtensionPackManifest.LOCAL_EXAMPLE);
        ExtensionPackManifest builtin = ExtensionPackManifest.parse(ExtensionPackManifest.BUILTIN);
        store.install(local, ExtensionPackStore.Source.LOCAL);
        store.install(builtin, ExtensionPackStore.Source.BUILTIN);
        require(!store.get(local.id).enabled && !store.get(builtin.id).enabled, "new installs must default to disabled");
        store.setEnabled(local.id, true);
        String before = fixture.getString("installed_v1", null);
        for (String invalid : new String[]{
                V1.replace(":1,", ":2,"), V1.replace(":1,", ":\"1\","),
                V1.replace("txt-report", "paragraph-inspect"),
                V1.replace(":1,", ":2,").replace("txt-report", "paragraph-inspect"),
                V1.replace("{", "{\"url\":\"test\","), V1.replace("{", "{\"schema\":1,"),
                V1.replace("[\"第\"]", "[]"), V1 + "{}"}) {
            try {
                ExtensionPackManifest.parse(invalid);
                throw new AssertionError("unexpected manifest accepted: " + invalid);
            } catch (IOException expected) { /* Rejected before installation. */ }
        }
        try {
            store.install(ExtensionPackManifest.parse(V1.replace("第", "#")), ExtensionPackStore.Source.LOCAL);
            throw new AssertionError("duplicate changed the existing installation");
        } catch (IOException expected) { /* Duplicate ID must not replace settings. */ }
        require(before.equals(fixture.getString("installed_v1", null)), "rejection changed settings");
        ExtensionPackStore reopened = new ExtensionPackStore(isolated);
        require(reopened.list().size() == 3 && reopened.get(local.id).enabled, "local example did not round trip");
        ExtensionPackStore.Installed old = reopened.get("qa.text-audit");
        require(old.enabled && old.source == ExtensionPackStore.Source.LOCAL, "old v1 state changed");
        String text = "# 标题\n第一章\n\n正文";
        require(ExtensionPackTextReport.analyze(text, old.manifest.prefixes).headings() == 1, "legacy report changed");
        require(ExtensionPackTextReport.analyze(text, reopened.get(local.id).manifest.prefixes).headings() == 2,
                "copied example did not apply its own prefixes");
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
