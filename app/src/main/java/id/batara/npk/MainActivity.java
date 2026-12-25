
package id.batara.npk;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.TextView;

import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.hoho.android.usbserial.driver.UsbSerialProber;

import java.util.List;

public class MainActivity extends android.app.Activity {
    private static final String ACTION_USB_PERMISSION = "id.batara.npk.USB_PERMISSION";
    private static final int SLAVE = 1;
    private static final int BAUD = 4800;
    private static final int START = 0;
    private static final int COUNT = 9;
    private static final long POLL_MS = 2000;

    private TextView tvStatus, tvData;
    private Button btnConnect;
    private UsbManager usbManager;
    private UsbSerialPort port;
    private volatile boolean polling = false;
    private Thread pollThread;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private final BroadcastReceiver permReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (ACTION_USB_PERMISSION.equals(i.getAction())) {
                if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                    openAndPoll();
                } else {
                    setStatus("Izin USB ditolak");
                }
            }
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        tvStatus = findViewById(R.id.tvStatus);
        tvData = findViewById(R.id.tvData);
        btnConnect = findViewById(R.id.btnConnect);
        usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);

        IntentFilter f = new IntentFilter(ACTION_USB_PERMISSION);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(permReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(permReceiver, f);
        }

        btnConnect.setOnClickListener(v -> {
            if (polling) stopPolling(); else requestAndConnect();
        });
    }

    private void requestAndConnect() {
        List<UsbSerialDriver> drivers =
                UsbSerialProber.getDefaultProber().findAllDrivers(usbManager);
        if (drivers.isEmpty()) {
            setStatus("Adaptor USB tidak ditemukan. Periksa OTG/adaptor.");
            return;
        }
        UsbDevice dev = drivers.get(0).getDevice();
        if (usbManager.hasPermission(dev)) {
            openAndPoll();
        } else {
            int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            PendingIntent pi = PendingIntent.getBroadcast(this, 0,
                    new Intent(ACTION_USB_PERMISSION).setPackage(getPackageName()), flags);
            usbManager.requestPermission(dev, pi);
        }
    }

    private void openAndPoll() {
        try {
            List<UsbSerialDriver> drivers =
                    UsbSerialProber.getDefaultProber().findAllDrivers(usbManager);
            if (drivers.isEmpty()) { setStatus("Adaptor tidak ditemukan"); return; }
            UsbSerialDriver driver = drivers.get(0);
            UsbDeviceConnection conn = usbManager.openDevice(driver.getDevice());
            if (conn == null) { setStatus("Gagal membuka perangkat USB"); return; }
            port = driver.getPorts().get(0);
            port.open(conn);
            port.setParameters(BAUD, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
            startPolling();
        } catch (Exception e) {
            setStatus("Gagal koneksi: " + e.getMessage());
        }
    }

    private void startPolling() {
        polling = true;
        ui.post(() -> btnConnect.setText("Berhenti"));
        setStatus("Terhubung, polling tiap " + (POLL_MS / 1000) + " detik");
        pollThread = new Thread(() -> {
            while (polling) {
                try {
                    int[] v = readOnce();
                    String text = format(v);
                    ui.post(() -> { tvData.setText(text); });
                    setStatus("OK · " + new java.text.SimpleDateFormat("HH:mm:ss",
                            java.util.Locale.getDefault()).format(new java.util.Date()));
                } catch (Exception e) {
                    setStatus("Error: " + e.getMessage());
                }
                try { Thread.sleep(POLL_MS); } catch (InterruptedException ignored) {}
            }
        });
        pollThread.start();
    }

    private int[] readOnce() throws Exception {
        // kosongkan sisa data di buffer
        byte[] junk = new byte[256];
        port.read(junk, 20);

        byte[] req = ModbusRtu.buildRead(SLAVE, START, COUNT);
        port.write(req, 500);

        int expected = 5 + COUNT * 2;
        byte[] resp = new byte[expected];
        int got = 0;
        long deadline = System.currentTimeMillis() + 1000;
        byte[] buf = new byte[64];
        while (got < expected && System.currentTimeMillis() < deadline) {
            int n = port.read(buf, 200);
            if (n > 0) {
                int copy = Math.min(n, expected - got);
                System.arraycopy(buf, 0, resp, got, copy);
                got += copy;
            }
        }
        if (got == 0) throw new Exception("Timeout, sensor tidak merespons");
        return ModbusRtu.parse(resp, got, SLAVE, COUNT);
    }

    private static short s(int v) { return (short) v; }

    private String format(int[] v) {
        return String.format(java.util.Locale.US,
                "Kelembapan : %.1f %%\n" +
                "Suhu       : %.1f °C\n" +
                "Konduktivitas: %d µS/cm\n" +
                "pH         : %.1f\n" +
                "N (sementara): %d mg/kg\n" +
                "P (sementara): %d mg/kg\n" +
                "K (sementara): %d mg/kg\n" +
                "Salinitas  : %d (referensi)\n" +
                "TDS        : %d (referensi)",
                v[0] / 10.0, s(v[1]) / 10.0, v[2], v[3] / 10.0,
                v[4], v[5], v[6], v[7], v[8]);
    }

    private void stopPolling() {
        polling = false;
        try { if (port != null) port.close(); } catch (Exception ignored) {}
        port = null;
        ui.post(() -> btnConnect.setText("Hubungkan & Mulai Polling"));
        setStatus("Dihentikan");
    }

    private void setStatus(String s) { ui.post(() -> tvStatus.setText("Status: " + s)); }

    @Override protected void onDestroy() {
        stopPolling();
        unregisterReceiver(permReceiver);
        super.onDestroy();
    }
}
