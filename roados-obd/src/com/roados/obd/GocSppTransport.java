package com.roados.obd;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Direct ELM327 SPP transport over Nowada/Goodcom's /dev/socket/goc_spp socket.
 * Bypasses Android's inactive BluetoothAdapter and works alongside Wireless CarPlay.
 */
public class GocSppTransport {
    private static final String DEFAULT_MAC = "0123456789BA";

    private volatile LocalSocket socket;
    private volatile InputStream in;
    private volatile OutputStream out;

    public static String detectObdMac() {
        try (BufferedReader br = new BufferedReader(new FileReader("/data/goc/bt_conf.ini"))) {
            String line;
            while ((line = br.readLine()) != null) {
                String t = line.trim();
                if (t.startsWith("obdaddr=")) {
                    String mac = t.substring("obdaddr=".length()).replace(":", "").trim();
                    if (mac.length() == 12) return mac;
                }
            }
        } catch (Exception ignored) {}
        return DEFAULT_MAC;
    }

    public synchronized boolean connect(String macNoColons) throws IOException {
        close();
        String mac = (macNoColons == null || macNoColons.trim().isEmpty())
                ? detectObdMac()
                : macNoColons.replace(":", "").trim().toUpperCase();
        if (mac.length() != 12) {
            throw new IOException("Expected 12-char MAC without colons, got: " + mac);
        }

        LocalSocket s = new LocalSocket();
        s.connect(new LocalSocketAddress("goc_spp", LocalSocketAddress.Namespace.RESERVED));
        s.setSoTimeout(3000);
        InputStream is = s.getInputStream();
        OutputStream os = s.getOutputStream();

        os.write(mac.getBytes(StandardCharsets.US_ASCII));
        os.flush();

        // Wait briefly for gocsdk_8800 RFCOMM connect & initial ATST19 OK> banner
        long deadline = System.currentTimeMillis() + 3500;
        byte[] buf = new byte[256];
        while (System.currentTimeMillis() < deadline) {
            if (is.available() > 0) {
                int n = is.read(buf);
                if (n > 0) break;
            }
            try { Thread.sleep(80); } catch (InterruptedException ignored) { break; }
        }
        drainAvailable(is);

        this.socket = s;
        this.in = is;
        this.out = os;
        return true;
    }

    public boolean isConnected() {
        return socket != null && socket.isConnected();
    }

    public synchronized String transact(String command, int timeoutMs) throws IOException {
        OutputStream os = this.out;
        InputStream is = this.in;
        if (os == null || is == null) throw new IOException("Not connected");

        drainAvailable(is);
        String wire = command.endsWith("\r") ? command : (command + "\r");
        os.write(wire.getBytes(StandardCharsets.US_ASCII));
        os.flush();

        StringBuilder sb = new StringBuilder();
        byte[] buf = new byte[512];
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (is.available() > 0) {
                int n = is.read(buf);
                if (n < 0) throw new IOException("EOF on goc_spp");
                String chunk = new String(buf, 0, n, StandardCharsets.US_ASCII);
                sb.append(chunk);
                if (chunk.indexOf('>') >= 0) {
                    return sb.toString();
                }
            } else {
                try { Thread.sleep(12); } catch (InterruptedException e) {
                    throw new IOException("Interrupted");
                }
            }
        }
        return sb.toString();
    }

    public synchronized void close() {
        LocalSocket s = this.socket;
        this.socket = null;
        this.in = null;
        this.out = null;
        if (s != null) {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    private static void drainAvailable(InputStream is) throws IOException {
        byte[] trash = new byte[256];
        while (is.available() > 0) {
            int n = is.read(trash);
            if (n <= 0) break;
        }
    }
}
