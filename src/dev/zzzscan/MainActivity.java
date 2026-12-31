package dev.zzzscan;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.view.View;
import android.widget.*;

import java.io.OutputStream;
import java.util.*;

import dev.zzzscan.core.*;

public final class MainActivity extends Activity {
    private static final String PCAPDROID = "com.emanuelef.remote_capture";
    private static final int REQ_START = 1, REQ_STOP = 2, REQ_SAVE = 3;
    private static final String[] GAMES = {"com.HoYoverse.Nap", "com.miHoYo.Nap"};

    private final Handler handler = new Handler();
    private Spinner region;
    private EditText game;
    private Button start, stop, copy, share, saveFile;
    private TextView status, counts;
    private CheckBox discs, agents, engines;
    private EditText[] levels = new EditText[3], rarities = new EditText[3];
    private LinearLayout root;
    private SharedPreferences prefs;
    private String message = "";

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getPreferences(MODE_PRIVATE);
        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        setContentView(scroll);

        button(L.russian ? "English" : "Русский", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                L.russian = !L.russian;
                getSharedPreferences("app", MODE_PRIVATE).edit().putBoolean("russian", L.russian).apply();
                message = "";
                recreate();
            }
        });

        text(L.t("Регион аккаунта", "Account region"));
        region = new Spinner(this);
        root.addView(region);
        text(L.t("Пакет игры", "Game package"));
        game = new EditText(this);
        game.setSingleLine();
        game.setText(prefs.getString("game", installedGame()));
        root.addView(game);

        start = button(L.t("Начать сканирование", "Start scanning"), new View.OnClickListener() {
            @Override
            public void onClick(View v) { startCapture(); }
        });
        stop = button(L.t("Остановить", "Stop"), new View.OnClickListener() {
            @Override
            public void onClick(View v) { stopCapture(); }
        });
        status = text(L.t("Загружаю данные игры…", "Loading game data…"));
        status.setTextIsSelectable(true);
        counts = text("");

        text(L.t("\nЧто экспортировать (мин. уровень и мин. редкость: B=3, A=4, S=5)", "\nWhat to export (min. level and min. rarity: B=3, A=4, S=5)"));
        discs = group(L.t("Диски", "Discs"), 0, 3);
        agents = group(L.t("Агенты", "Agents"), 1, 4);
        engines = group(L.t("Амплификаторы", "W-Engines"), 2, 3);

        copy = button(L.t("Копировать JSON", "Copy JSON"), new View.OnClickListener() {
            @Override
            public void onClick(View v) { copy(); }
        });
        share = button(L.t("Поделиться", "Share"), new View.OnClickListener() {
            @Override
            public void onClick(View v) { share(); }
        });
        saveFile = button(L.t("Сохранить в файл", "Save to file"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("application/json").putExtra(Intent.EXTRA_TITLE, "zzz-inventory.json");
                startActivityForResult(i, REQ_SAVE);
            }
        });

        button(L.t("Поделиться журналом (если что-то не работает)", "Share log (if something is wrong)"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, App.report());
                startActivity(Intent.createChooser(i, L.t("Отправить журнал", "Send log")));
            }
        });

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 0);
        }
        if (CaptureService.data != null) { // the screen was recreated: rotation or language switch
            message = L.t("Выберите регион и начните сканирование. Игру перед этим закройте.", "Choose a region and start scanning. Close the game first.");
            showRegions();
        } else {
            load();
        }
    }

    private void load() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final StringBuilder warnings = new StringBuilder();
                try {
                    CaptureService.data = Repo.load(getApplicationContext(), warnings);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            message = warnings + L.t("Выберите регион и начните сканирование. Игру перед этим закройте.", "Choose a region and start scanning. Close the game first.");
                            showRegions();
                        }
                    });
                } catch (final Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() { message = e.getMessage() + L.t("\nПерезапустите приложение, когда будет сеть.", "\nRestart the app when you are online."); }
                    });
                }
            }
        }).start();
    }

    private void showRegions() {
        List<String> names = new ArrayList<>(CaptureService.data.seeds.keySet());
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        region.setAdapter(adapter);
        region.setSelection(Math.max(0, names.indexOf(prefs.getString("region", "Europe"))));
    }

    private String installedGame() {
        for (String p : GAMES) {
            if (getPackageManager().getLaunchIntentForPackage(p) != null) return p;
        }
        return GAMES[0];
    }

    private Intent pcapdroid(String action) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setClassName(PCAPDROID, PCAPDROID + ".activities.CaptureCtrl");
        i.putExtra("action", action);
        return i;
    }

    private void startCapture() {
        String name = (String) region.getSelectedItem();
        final String target = game.getText().toString().trim();
        if (CaptureService.data == null || name == null || target.length() == 0) return;
        prefs.edit().putString("region", name).putString("game", target).apply();
        CaptureService.seed = CaptureService.data.seeds.get(name);
        CaptureService.inventory.clear();
        message = "";
        Intent service = new Intent(this, CaptureService.class);
        stopService(service);
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                Context.class.getMethod("startForegroundService", Intent.class).invoke(this, service);
            } catch (Exception e) {
                message = L.t("Не удалось запустить службу: ", "Could not start the service: ") + e;
                return;
            }
        } else {
            startService(service);
        }
        handler.postDelayed(new Runnable() { // give the server socket time to open
            @Override
            public void run() {
                if (!CaptureService.running) return;
                Intent i = pcapdroid("start");
                i.putExtra("pcap_dump_mode", "tcp_exporter");
                i.putExtra("collector_host", "127.0.0.1");
                i.putExtra("collector_port", String.valueOf(CaptureService.PORT));
                i.putExtra("app_filter", target);
                i.putExtra("root_capture", "false");
                try {
                    startActivityForResult(i, REQ_START);
                } catch (ActivityNotFoundException e) {
                    message = L.t("Установите PCAPdroid (1.8.6 или новее) и повторите.", "Install PCAPdroid (1.8.6 or newer) and try again.");
                    stopService(new Intent(MainActivity.this, CaptureService.class));
                    open("https://play.google.com/store/apps/details?id=" + PCAPDROID);
                }
            }
        }, 700);
    }

    private void open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException ignored) {
            // no browser or store
        }
    }

    private void stopCapture() {
        try {
            startActivityForResult(pcapdroid("stop"), REQ_STOP);
        } catch (ActivityNotFoundException ignored) {
            // PCAPdroid was removed
        }
        stopService(new Intent(this, CaptureService.class));
        message = L.t("Остановлено.", "Stopped.");
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == REQ_START && result != RESULT_OK) {
            message = L.t("PCAPdroid не запустил захват (отклонён запрос?).", "PCAPdroid did not start the capture (request denied?).");
            stopService(new Intent(this, CaptureService.class));
        } else if (request == REQ_SAVE && result == RESULT_OK && data != null) {
            try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                out.write(json().getBytes("UTF-8"));
                toast(L.t("Сохранено", "Saved"));
            } catch (Exception e) {
                toast(L.t("Ошибка: ", "Error: ") + e.getMessage());
            }
        }
    }

    private String json() {
        Inventory.Settings s = new Inventory.Settings();
        s.discs = discs.isChecked();
        s.agents = agents.isChecked();
        s.engines = engines.isChecked();
        s.minDiscLevel = number(levels[0], 0);
        s.minDiscRarity = number(rarities[0], 3);
        s.minAgentLevel = number(levels[1], 0);
        s.minAgentRarity = number(rarities[1], 4);
        s.minEngineLevel = number(levels[2], 0);
        s.minEngineRarity = number(rarities[2], 3);
        List<String> skipped = new ArrayList<>();
        String json = CaptureService.inventory.export(CaptureService.data, s, skipped);
        if (!skipped.isEmpty()) message = L.t("Пропущены неизвестные предметы: ", "Unknown items skipped: ") + skipped.size();
        return json;
    }

    private void copy() {
        try {
            ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                    .setPrimaryClip(ClipData.newPlainText("ZOD", json()));
            toast(L.t("Скопировано", "Copied"));
        } catch (RuntimeException e) {
            toast(L.t("Слишком большой объём для буфера, используйте «Сохранить в файл»", "Too large for the clipboard, use “Save to file”"));
        }
    }

    private void share() {
        try {
            Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, json());
            startActivity(Intent.createChooser(i, L.t("Отправить", "Send")));
        } catch (RuntimeException e) {
            toast(L.t("Слишком большой объём, используйте «Сохранить в файл»", "Too large, use “Save to file”"));
        }
    }

    private void refresh() {
        boolean ready = CaptureService.data != null;
        boolean running = CaptureService.running;
        start.setEnabled(ready && !running);
        stop.setEnabled(running);
        region.setEnabled(!running);
        Inventory inv = CaptureService.inventory;
        int a, e, d;
        synchronized (inv) {
            a = inv.agents.size();
            e = inv.engines.size();
            d = inv.discs.size();
        }
        String text = running ? CaptureService.status : message;
        if (ready && (running || message.length() > 0) && !text.contentEquals(status.getText())) status.setText(text);
        else if (!ready && message.length() > 0) status.setText(message);
        counts.setText(L.t("Агенты: ", "Agents: ") + a + L.t("   Амплификаторы: ", "   W-Engines: ") + e
                + L.t("   Диски: ", "   Discs: ") + d);
        boolean any = ready && a + e + d > 0;
        copy.setEnabled(any);
        share.setEnabled(any);
        saveFile.setEnabled(any);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    private TextView text(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        root.addView(t);
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        root.addView(b);
        return b;
    }

    private CheckBox group(String title, int index, int rarity) {
        LinearLayout row = new LinearLayout(this);
        CheckBox box = new CheckBox(this);
        box.setText(title);
        box.setChecked(true);
        row.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
        levels[index] = field(row, "0");
        rarities[index] = field(row, String.valueOf(rarity));
        root.addView(row);
        return box;
    }

    private EditText field(LinearLayout row, String value) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(value);
        e.setEms(3);
        row.addView(e);
        return e;
    }

    private static int number(EditText e, int fallback) {
        try {
            return Integer.parseInt(e.getText().toString());
        } catch (NumberFormatException x) {
            return fallback;
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
