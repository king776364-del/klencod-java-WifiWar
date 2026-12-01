package com.example.wifiwar;

import android.content.Context;
import android.net.wifi.WifiManager;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** UDP broadcast over the local Wi-Fi / hotspot network. No internet and no server needed. */
public class NetManager {

    public static final int PORT = 47777;
    public static final String MAGIC = "WW1";
    private static final Charset UTF8 = Charset.forName("UTF-8");

    public interface Listener {
        void onPacket(String[] parts);
    }

    private final Listener listener;
    private DatagramSocket socket;
    private volatile boolean running;
    private WifiManager.MulticastLock mLock;
    private final ExecutorService sender = Executors.newSingleThreadExecutor();
    private volatile List<InetAddress> targets = new ArrayList<InetAddress>();
    private long lastRefresh = 0;

    public NetManager(Listener l) {
        this.listener = l;
    }

    public boolean start(Context ctx) {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                mLock = wm.createMulticastLock("wifiwar");
                mLock.setReferenceCounted(false);
                mLock.acquire();
            }
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(PORT));
            socket.setBroadcast(true);
            running = true;
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    recvLoop();
                }
            }, "ww-recv");
            t.setDaemon(true);
            t.start();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void recvLoop() {
        byte[] buf = new byte[1024];
        while (running) {
            try {
                DatagramPacket dp = new DatagramPacket(buf, buf.length);
                socket.receive(dp);
                String s = new String(dp.getData(), 0, dp.getLength(), UTF8);
                String[] p = s.split("\\|", -1);
                if (p.length >= 2 && MAGIC.equals(p[0])) {
                    listener.onPacket(p);
                }
            } catch (Exception e) {
                if (!running) break;
            }
        }
    }

    public void send(final String msg) {
        if (!running) return;
        try {
            sender.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        long now = System.currentTimeMillis();
                        if (now - lastRefresh > 4000) {
                            refreshTargets();
                            lastRefresh = now;
                        }
                        byte[] b = (MAGIC + "|" + msg).getBytes(UTF8);
                        for (InetAddress a : targets) {
                            try {
                                socket.send(new DatagramPacket(b, b.length, a, PORT));
                            } catch (Exception ignored) {
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }
            });
        } catch (Exception ignored) {
        }
    }

    private void refreshTargets() {
        List<InetAddress> list = new ArrayList<InetAddress>();
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            while (en != null && en.hasMoreElements()) {
                NetworkInterface ni = en.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress b = ia.getBroadcast();
                    if (b != null) list.add(b);
                }
            }
        } catch (Exception ignored) {
        }
        try {
            list.add(InetAddress.getByName("255.255.255.255"));
        } catch (Exception ignored) {
        }
        targets = list;
    }

    public void stop() {
        running = false;
        sender.shutdown();
        try {
            sender.awaitTermination(300, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        }
        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {
        }
        try {
            if (mLock != null && mLock.isHeld()) mLock.release();
        } catch (Exception ignored) {
        }
    }
}
