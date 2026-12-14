package com.juanmi.apps;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

/** Pantalla que aparece al añadir el widget: elige qué pestaña mostrar. */
public class GuiaWidgetConfig extends Activity {

    private int id = AppWidgetManager.INVALID_APPWIDGET_ID;
    private final ArrayList<String> claves = new ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setResult(RESULT_CANCELED);

        Bundle extras = getIntent().getExtras();
        if (extras != null) {
            id = extras.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        }
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish();
            return;
        }

        JSONObject o = GuiaWidget.datos(this);
        ArrayList<String> nombres = new ArrayList<>();
        JSONArray ps = o.optJSONArray("pestanas");
        if (ps != null) {
            for (int i = 0; i < ps.length(); i++) {
                JSONObject x = ps.optJSONObject(i);
                if (x == null) continue;
                claves.add(x.optString("k"));
                nombres.add(x.optString("n", x.optString("k")));
            }
        }

        if (claves.isEmpty()) {
            TextView t = new TextView(this);
            t.setText("Abre Guía TV una vez y vuelve a añadir el widget.");
            t.setPadding(48, 48, 48, 48);
            setContentView(t);
            return;
        }

        ListView lista = new ListView(this);
        lista.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, nombres));
        lista.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int pos, long itemId) {
                elegir(claves.get(pos));
            }
        });
        setContentView(lista);
    }

    private void elegir(String clave) {
        getSharedPreferences(GuiaWidget.PREFS_TAB, MODE_PRIVATE).edit().putString("tab_" + id, clave).apply();
        AppWidgetManager.getInstance(this).updateAppWidget(id, GuiaWidget.vista(this, id));
        Intent r = new Intent();
        r.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        setResult(RESULT_OK, r);
        finish();
    }
}
