package app.pixsync;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import java.net.*;

/** Listens on the local Wi-Fi and announces itself so the iPhone finds it without typing addresses. */
final class Server {
    interface Events extends Session.Listener {
        void waiting();
        void problem(String text);
    }

    private final Context ctx;
    private final String code;
    private final Session.Store store;
    private final Events ui;
    private volatile ServerSocket socket;
    private volatile Socket client;
    private NsdManager nsd;
    private NsdManager.RegistrationListener registration;

    Server(Context c, String code, Session.Store store, Events ui) {
        ctx = c.getApplicationContext();
        this.code = code;
        this.store = store;
        this.ui = ui;
    }

    void start() {
        try {
            socket = new ServerSocket(0);
        } catch (Exception e) {
            ui.problem("Couldn't open a network port");
            return;
        }
        announce(socket.getLocalPort());
        final ServerSocket s = socket;
        new Thread("pixsync-server") {
            @Override public void run() {
                byte[] key;
                try {
                    key = Crypto.masterKey(code);
                } catch (Exception e) {
                    ui.problem("This phone can't create the encryption key");
                    return;
                }
                ui.waiting();
                while (!s.isClosed()) {
                    try {
                        client = s.accept();
                        client.setSoTimeout(120000);
                        Crypto.Channel ch = new Crypto.Channel(client.getInputStream(), client.getOutputStream(), key);
                        new Session(ch, store, ui).run();
                    } catch (javax.crypto.AEADBadTagException e) {
                        ui.problem("Wrong pairing code on the iPhone");
                    } catch (Exception e) {
                        if (!s.isClosed()) ui.waiting();
                    } finally {
                        try { if (client != null) client.close(); } catch (Exception ignored) { }
                    }
                }
            }
        }.start();
    }

    private void announce(int port) {
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName("PixSync " + Build.MODEL);
        info.setServiceType("_pixsync._tcp.");
        info.setPort(port);
        nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
        registration = new NsdManager.RegistrationListener() {
            public void onRegistrationFailed(NsdServiceInfo i, int e) { ui.problem("Couldn't announce on Wi-Fi"); }
            public void onUnregistrationFailed(NsdServiceInfo i, int e) { }
            public void onServiceRegistered(NsdServiceInfo i) { }
            public void onServiceUnregistered(NsdServiceInfo i) { }
        };
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration);
    }

    void stop() {
        try { if (registration != null) nsd.unregisterService(registration); } catch (Exception ignored) { }
        registration = null;
        try { if (socket != null) socket.close(); } catch (Exception ignored) { }
        try { if (client != null) client.close(); } catch (Exception ignored) { }
    }
}
