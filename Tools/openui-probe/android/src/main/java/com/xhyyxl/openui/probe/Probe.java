package com.xhyyxl.openui.probe;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.util.Base64;
import com.xhyyxl.paperbutterfly.openui.OpenUIComponent;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

public final class Probe extends Instrumentation {
    private static native String evaluate(String bundle, String input);

    private String readAsset(String name) throws Exception {
        try (InputStream stream = getContext().getAssets().open(name)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = stream.read(buffer)) != -1) bytes.write(buffer, 0, count);
            return bytes.toString("UTF-8");
        }
    }

    private static void checkComponents(Object value) throws Exception {
        if (value instanceof JSONArray items) {
            for (int i = 0; i < items.length(); i++) checkComponents(items.get(i));
        } else if (value instanceof JSONObject node) {
            JSONObject props = node.optJSONObject("props");
            if (node.has("name") && props != null) {
                OpenUIComponent component = OpenUIComponent.valueOf(node.getString("name"));
                Set<String> keys = new HashSet<>();
                props.keys().forEachRemaining(keys::add);
                if (!component.getOrdered().containsAll(keys) || !keys.containsAll(component.getRequired())) {
                    throw new IllegalStateException("Unexpected fields for " + component.name());
                }
            }
            Iterator<String> keys = node.keys();
            while (keys.hasNext()) checkComponents(node.get(keys.next()));
        }
    }

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        String current = "startup";
        try {
            System.loadLibrary("openui_probe");
            JSONArray cases = new JSONArray(readAsset("suite.json"));
            JSONArray actual = new JSONArray();
            for (int i = 0; i < cases.length(); i++) {
                JSONObject item = cases.getJSONObject(i);
                current = item.getString("name");
                String value = evaluate(readAsset(item.getString("bundle")), item.getString("input"));
                JSONObject tree = new JSONObject(value);
                if (item.getString("bundle").equals("catalog-probe.js")) checkComponents(tree);
                actual.put(new JSONObject().put("name", current).put("value", tree));
            }
            result.putString("actual", Base64.encodeToString(actual.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
            finish(Activity.RESULT_OK, result);
        } catch (Exception | LinkageError error) {
            result.putString("error", current + " " + error);
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
