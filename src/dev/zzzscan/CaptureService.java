package dev.zzzscan;

import android.app.*;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import java.io.IOException;
import java.net.*;

import dev.zzzscan.core.*;

/** Foreground service: keeps listening while the game is on screen. */
public final class CaptureService extends Service {
    static final int PORT = 45123;

    // The activity lives in the same process and polls these.
    static final Inventory inventory = new Inventory();
    static volatile GameData data;
    static volatile long seed;
    static volatile String status = "";
    static volatile boolean running;

    private ServerSocket server;
    private volatile Socket client;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        foreground();
        if (server != null) return START_NOT_STICKY;
        if (data == null) { // restarted by the system without state
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT));
        } catch (IOException e) {
            status = L.t("Не удалось открыть порт ", "Could not open port ") + PORT + ": " + e.getMessage();
            server = null;
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        setStatus(L.t("Жду PCAPdroid…", "Waiting for PCAPdroid…"));
        final ServerSocket listening = server;
        new Thread(new Runnable() {
            @Override
            public void run() { accept(listening); }
        }, "pcap").start();
        return START_NOT_STICKY;
    }

    private void accept(ServerSocket listening) {
        while (!listening.isClosed()) {
            Decoder current = null;
            try (Socket socket = listening.accept()) {
                client = socket;
                setStatus(L.t("PCAPdroid подключён. Теперь запустите игру и войдите в аккаунт.", "PCAPdroid connected. Now start the game and log in."));
                Decoder decoder = new Decoder(data, seed, inventory, new Decoder.Listener() {
                    @Override
                    public void onStatus(String s) { setStatus(s); }
                });
                decoder.trace = new Decoder.Trace() {
                    @Override
                    public void onTrace(String line) { App.log(line); }
                };
                current = decoder;
                Pcap.read(socket.getInputStream(), decoder, new Runnable() {
                    @Override
                    public void run() { setStatus(L.t("Вижу трафик игры, жду входа в аккаунт…", "Game traffic detected, waiting for login…")); }
                });
                App.log("PCAP stream ended");
            } catch (Throwable e) { // errors such as OutOfMemoryError must not take the app down
                App.log("capture: " + android.util.Log.getStackTraceString(e));
                if (!listening.isClosed()) status = L.t("Ошибка захвата: ", "Capture error: ") + e;
            } finally {
                if (current != null) current.report();
            }
        }
    }

    private static void setStatus(String s) {
        status = s;
        App.log(s);
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        App.log("memory pressure, level " + level);
    }

    private void foreground() {
        Notification.Builder b = new Notification.Builder(this);
        if (Build.VERSION.SDK_INT >= 26) {
            // Notification channels are newer than the SDK stubs this project is built against.
            try {
                Class<?> channelClass = Class.forName("android.app.NotificationChannel");
                Object channel = channelClass.getConstructor(String.class, CharSequence.class, int.class)
                        .newInstance("capture", L.t("Сканирование", "Scanning"), 2);
                NotificationManager.class.getMethod("createNotificationChannel", channelClass)
                        .invoke(getSystemService(NOTIFICATION_SERVICE), channel);
                Notification.Builder.class.getMethod("setChannelId", String.class).invoke(b, "capture");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                0x04000000 /* FLAG_IMMUTABLE */);
        startForeground(1, b.setSmallIcon(R.drawable.icon).setContentTitle("ZZZ Scanner")
                .setContentText(L.t("Жду данные из игры", "Waiting for game data")).setContentIntent(open).setOngoing(true).build());
    }

    @Override
    public void onDestroy() {
        running = false;
        App.log("service stopped");
        try {
            if (server != null) server.close();
            if (client != null) client.close();
        } catch (IOException ignored) {
            // closing anyway
        }
        server = null;
    }
}
