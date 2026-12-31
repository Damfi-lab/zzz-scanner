package dev.zzzscan;

import android.content.Context;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;

import dev.zzzscan.core.GameData;
import dev.zzzscan.core.L;
import dev.zzzscan.core.Json;

/** Downloads and caches game data; the bundled copy of datamine/nap is the fallback. */
final class Repo {
    private static final String UPSTREAM = "https://github.com/AleXu224/zzz_packet_capture/raw/refs/heads/master/assets/";
    private static final String NANOKA = "https://static.nanoka.cc/";

    static GameData load(Context c, StringBuilder warnings) throws IOException {
        // Refresh the game definitions from the original project. Both files are replaced together.
        try {
            String datamine = fetch(UPSTREAM + "datamine.json");
            String nap = fetch(UPSTREAM + "nap.json");
            new GameData(datamine, nap); // validate before saving
            save(c, "datamine.json", datamine);
            save(c, "nap.json", nap);
        } catch (Exception e) {
            warnings.append(L.t("Не удалось обновить определения игры, использую сохранённые.\n", "Could not update game definitions, using saved ones.\n"));
        }
        GameData data = new GameData(cached(c, "datamine.json"), cached(c, "nap.json"));

        try {
            Map<String, Object> manifest = Json.obj(Json.parse(fetch(NANOKA + "manifest.json")));
            String base = NANOKA + "zzz/" + Json.obj(manifest.get("zzz")).get("live") + "/";
            String characters = fetch(base + "character.json");
            String equipment = fetch(base + "equipment.json");
            String weapons = fetch(base + "weapon.json");
            data.loadNames(characters, equipment, weapons);
            save(c, "character.json", characters);
            save(c, "equipment.json", equipment);
            save(c, "weapon.json", weapons);
        } catch (Exception e) {
            if (!new File(c.getFilesDir(), "weapon.json").exists()) {
                throw new IOException(L.t("Не удалось скачать названия предметов с nanoka.cc: ", "Could not download item names from nanoka.cc: ") + e.getMessage());
            }
            data.loadNames(cached(c, "character.json"), cached(c, "equipment.json"), cached(c, "weapon.json"));
            warnings.append(L.t("nanoka.cc недоступен, использую сохранённые названия.\n", "nanoka.cc is unavailable, using saved names.\n"));
        }
        return data;
    }

    private static String fetch(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(20000);
        try {
            if (h.getResponseCode() != 200) throw new IOException("HTTP " + h.getResponseCode());
            return read(h.getInputStream());
        } finally {
            h.disconnect();
        }
    }

    private static String cached(Context c, String name) throws IOException {
        File f = new File(c.getFilesDir(), name);
        return read(f.exists() ? new FileInputStream(f) : c.getAssets().open(name));
    }

    private static void save(Context c, String name, String text) throws IOException {
        File tmp = new File(c.getFilesDir(), name + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(text.getBytes("UTF-8"));
        }
        if (!tmp.renameTo(new File(c.getFilesDir(), name))) throw new IOException("rename failed");
    }

    private static String read(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }
}
