package com.stadiastudio.tv;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;
import android.view.InputDevice;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class StadiaGattBridge {
    private static final String TAG = "StadiaGattBridge";

    private static final UUID HID_SERVICE_UUID     = UUID.fromString("00001812-0000-1000-8000-00805f9b34fb");
    private static final UUID HID_REPORT_UUID      = UUID.fromString("00002a4d-0000-1000-8000-00805f9b34fb");
    private static final UUID BATTERY_SERVICE_UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb");
    private static final UUID BATTERY_LEVEL_UUID   = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb");

    public interface Listener {
        void onDevicesChanged(List<BluetoothDevice> devices, int activeIndex);
        void onGattStatus(String status, boolean ready);
        void onBatteryLevel(int percent);
        void onLog(String msg);
    }

    private final Context context;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExec = Executors.newSingleThreadExecutor();
    private final List<BluetoothDevice> devices = new ArrayList<>();

    private int activeIndex = 0;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic outputChar;
    private BluetoothGattCharacteristic batteryChar;
    private boolean gattReady = false;
    private int batteryPercent = -1;
    private String statusText = "HID ONLY";

    private Runnable stopPulseTask;
    private final Runnable batteryPollTask = new Runnable() {
        @Override
        public void run() {
            readBattery();
            handler.postDelayed(this, 15000L);
        }
    };

    public StadiaGattBridge(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public List<BluetoothDevice> getDevices() {
        return devices;
    }

    public BluetoothDevice getActiveDevice() {
        if (devices.isEmpty() || activeIndex < 0 || activeIndex >= devices.size()) return null;
        return devices.get(activeIndex);
    }

    public String getActiveMac() {
        BluetoothDevice d = getActiveDevice();
        return d != null ? d.getAddress() : "default";
    }

    public int getActiveIndex() {
        return activeIndex;
    }

    public boolean isGattReady() {
        return gattReady;
    }

    public int getBatteryPercent() {
        return batteryPercent;
    }

    public String getStatusText() {
        return statusText;
    }

    public void start() {
        refreshDevices();
        connectActive();
        handler.removeCallbacks(batteryPollTask);
        handler.postDelayed(batteryPollTask, 4000L);
    }

    public void stop() {
        handler.removeCallbacks(batteryPollTask);
        cancelPulseStop();
        closeGatt();
    }

    public void refreshDevices() {
        devices.clear();
        try {
            BluetoothManager bm = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
            if (adapter != null && adapter.isEnabled()) {
                Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                if (bonded != null) {
                    for (BluetoothDevice d : bonded) {
                        String name = safeName(d);
                        if (name.contains("Xbox Wireless Controller") || name.contains("Stadia")) {
                            devices.add(d);
                        }
                    }
                }
            }
        } catch (SecurityException e) {
            Log.w(TAG, "BLUETOOTH_CONNECT denied", e);
            updateStatus("NO BT PERM", false);
        }
        if (activeIndex >= devices.size()) activeIndex = 0;
        listener.onDevicesChanged(new ArrayList<>(devices), activeIndex);
    }

    public void selectDevice(int idx) {
        if (idx < 0 || idx >= devices.size()) return;
        if (idx == activeIndex && gatt != null) return;
        activeIndex = idx;
        listener.onDevicesChanged(new ArrayList<>(devices), activeIndex);
        connectActive();
    }

    private void closeGatt() {
        gattReady = false;
        outputChar = null;
        batteryChar = null;
        if (gatt != null) {
            try {
                Log.i(TAG, "CLOSE gatt mac=" + gatt.getDevice().getAddress());
                gatt.disconnect();
                gatt.close();
            } catch (SecurityException | IllegalStateException ignored) {}
            gatt = null;
        }
    }

    public void connectActive() {
        closeGatt();
        BluetoothDevice dev = getActiveDevice();
        if (dev == null) {
            updateStatus("NO BONDED PAD", false);
            return;
        }
        updateStatus("CONNECTING...", false);
        try {
            gatt = dev.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        } catch (SecurityException e) {
            Log.w(TAG, "connectGatt denied", e);
            updateStatus("NO BT PERM", false);
        }
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (g != gatt) return;
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                handler.post(() -> updateStatus("DISCOVERING...", false));
                try {
                    g.discoverServices();
                } catch (SecurityException e) {
                    handler.post(() -> updateStatus("NO BT PERM", false));
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                handler.post(() -> {
                    outputChar = null;
                    batteryChar = null;
                    gattReady = false;
                    updateStatus("HID ONLY", false);
                });
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (g != gatt) return;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                handler.post(() -> updateStatus("GATT ERR " + status, false));
                return;
            }
            BluetoothGattCharacteristic foundOut = null;
            BluetoothGattCharacteristic foundBat = null;

            BluetoothGattService hid = g.getService(HID_SERVICE_UUID);
            if (hid != null) {
                Log.i(TAG, "HID 0x1812 on " + g.getDevice().getAddress() + " chars=" + hid.getCharacteristics().size());
                for (BluetoothGattCharacteristic c : hid.getCharacteristics()) {
                    int props = c.getProperties();
                    Log.i(TAG, "  char uuid=" + c.getUuid() + " inst=" + c.getInstanceId()
                            + " props=0x" + Integer.toHexString(props));
                    if (HID_REPORT_UUID.equals(c.getUuid())) {
                        boolean canWriteNoRsp = (props & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0;
                        boolean canWrite = (props & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0;
                        if (canWriteNoRsp || canWrite) {
                            if (foundOut == null || canWriteNoRsp) {
                                foundOut = c;
                            }
                        }
                    }
                }
            }

            if (foundOut != null) {
                Log.i(TAG, "SELECTED outputChar mac=" + g.getDevice().getAddress()
                        + " inst=" + foundOut.getInstanceId()
                        + " props=0x" + Integer.toHexString(foundOut.getProperties()));
            } else {
                Log.w(TAG, "NO writable 0x2A4D char found on " + g.getDevice().getAddress());
            }

            BluetoothGattService bat = g.getService(BATTERY_SERVICE_UUID);
            if (bat != null) {
                foundBat = bat.getCharacteristic(BATTERY_LEVEL_UUID);
            }

            outputChar = foundOut;
            batteryChar = foundBat;
            final boolean ready = (foundOut != null);
            final String mac = g.getDevice().getAddress();
            handler.post(() -> {
                gattReady = ready;
                if (ready) {
                    updateStatus("HIDRAW+GATT", true);
                    listener.onLog("Ready on " + mac + " (hidraw+GATT)");
                } else {
                    updateStatus("HID ONLY", false);
                }
                readBattery();
            });
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            final String mac = g.getDevice().getAddress();
            final String tail = mac.length() >= 5 ? mac.substring(mac.length() - 5) : mac;
            Log.i(TAG, "WRITE_CB mac=" + mac + " inst=" + c.getInstanceId()
                    + " status=" + status + (status == BluetoothGatt.GATT_SUCCESS ? " (OK)" : " (ERR)"));
            handler.post(() -> listener.onLog(
                    "ACK " + tail + " status=" + status + (status == BluetoothGatt.GATT_SUCCESS ? " OK ✓" : " ERR")));
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS && BATTERY_LEVEL_UUID.equals(c.getUuid())) {
                byte[] val = c.getValue();
                if (val != null && val.length > 0) {
                    int pct = val[0] & 0xff;
                    handler.post(() -> {
                        batteryPercent = pct;
                        listener.onBatteryLevel(pct);
                    });
                }
            }
        }
    };

    public void readBattery() {
        if (gatt == null || batteryChar == null) return;
        try {
            gatt.readCharacteristic(batteryChar);
        } catch (SecurityException ignored) {}
    }

    public boolean sendStudioConfig(int ledMode, int rumbleGain, int stickCurve, int nintendoSwap, int turboMask) {
        final String targetMac = getActiveMac();
        final byte[] pkt = new byte[8];
        pkt[0] = (byte) 0xA5;
        pkt[1] = (byte) 0x5A;
        pkt[2] = (byte) (ledMode & 0x03);
        pkt[3] = (byte) Math.max(0, Math.min(100, rumbleGain));
        pkt[4] = (byte) Math.max(0, Math.min(2, stickCurve));
        pkt[5] = (byte) (nintendoSwap != 0 ? 1 : 0);
        pkt[6] = (byte) (turboMask & 0x7E);
        pkt[7] = (byte) ((pkt[2] ^ pkt[3] ^ pkt[4] ^ pkt[5] ^ pkt[6] ^ 0x5A) & 0xFF);
        final String tail = targetMac.length() >= 5 ? targetMac.substring(targetMac.length() - 5) : targetMac;
        dispatchWriteAsync(targetMac, pkt, "TX " + tail + " 0xA55A led=" + ledMode + " gain=" + (pkt[3] & 0xff)
                + "% curve=" + stickCurve + " swap=" + pkt[5] + " turbo=0x" + Integer.toHexString(pkt[6] & 0xff));
        return true;
    }

    public void sendRumblePulse(int leftPct, int rightPct, long durationMs, int inputDeviceId) {
        cancelPulseStop();
        final String targetMac = getActiveMac();
        int l = Math.max(0, Math.min(100, leftPct));
        int r = Math.max(0, Math.min(100, rightPct));

        final byte[] pkt = new byte[8];
        pkt[0] = (byte) 0xA6;
        pkt[1] = (byte) 0x5A;
        pkt[2] = 0;
        pkt[3] = (byte) l;
        pkt[4] = (byte) r;
        pkt[5] = 0;
        pkt[6] = 0;
        pkt[7] = (byte) ((pkt[2] ^ pkt[3] ^ pkt[4] ^ pkt[5] ^ pkt[6] ^ 0x5A) & 0xFF);

        final String tail = targetMac.length() >= 5 ? targetMac.substring(targetMac.length() - 5) : targetMac;
        ioExec.execute(() -> {
            if (!writeViaHidraw(targetMac, pkt)) {
                if (!writeGattFallback(pkt)) {
                    handler.post(() -> vibrateViaInputDevice(inputDeviceId, Math.max(l, r), durationMs));
                }
            }
        });

        stopPulseTask = () -> stopRumbleForMac(targetMac, inputDeviceId);
        handler.postDelayed(stopPulseTask, durationMs);
    }

    public void stopRumble(int inputDeviceId) {
        stopRumbleForMac(getActiveMac(), inputDeviceId);
    }

    private void stopRumbleForMac(String targetMac, int inputDeviceId) {
        cancelPulseStop();
        final byte[] pkt = new byte[8];
        pkt[0] = (byte) 0xA6;
        pkt[1] = (byte) 0x5A;
        pkt[7] = (byte) 0x5A;
        ioExec.execute(() -> {
            if (!writeViaHidraw(targetMac, pkt)) {
                writeGattFallback(pkt);
            }
        });
        vibrateViaInputDevice(inputDeviceId, 0, 0);
    }

    private void cancelPulseStop() {
        if (stopPulseTask != null) {
            handler.removeCallbacks(stopPulseTask);
            stopPulseTask = null;
        }
    }

    private void vibrateViaInputDevice(int deviceId, int pct, long durationMs) {
        try {
            InputDevice dev = InputDevice.getDevice(deviceId);
            if (dev == null) return;
            VibratorManager vm = dev.getVibratorManager();
            if (vm == null) return;
            int[] ids = vm.getVibratorIds();
            if (ids == null || ids.length == 0) return;
            if (pct <= 0 || durationMs <= 0) {
                vm.cancel();
            } else {
                int amp = Math.max(1, Math.min(255, (pct * 255) / 100));
                VibrationEffect eff = VibrationEffect.createOneShot(durationMs, amp);
                for (int id : ids) {
                    Vibrator v = vm.getVibrator(id);
                    if (v != null && v.hasVibrator()) v.vibrate(eff);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "VibratorManager error", e);
        }
    }

    private void dispatchWriteAsync(String targetMac, byte[] data8, String summary) {
        ioExec.execute(() -> {
            if (!writeViaHidraw(targetMac, data8)) {
                boolean gattOk = writeGattFallback(data8);
                handler.post(() -> listener.onLog(gattOk ? (summary + " (GATT)") : ("FAIL " + targetMac + " (hidraw+GATT blocked)")));
            }
        });
    }

    private boolean writeViaHidraw(String targetMac, byte[] data8) {
        if (targetMac == null || targetMac.equals("default") || data8 == null || data8.length != 8) {
            return false;
        }
        final String macLower = targetMac.toLowerCase(Locale.US);
        final String tail = targetMac.length() >= 5 ? targetMac.substring(targetMac.length() - 5) : targetMac;
        final String suBin = new File("/data/local/tmp/su").exists() ? "/data/local/tmp/su" : "su";
        try {
            File pktFile = new File(context.getCacheDir(), "stadia_pkt.bin");
            byte[] pkt9 = new byte[9];
            pkt9[0] = 0x03; // HID Report ID 3 (Xbox BLE Output Report)
            System.arraycopy(data8, 0, pkt9, 1, 8);
            try (FileOutputStream fos = new FileOutputStream(pktFile)) {
                fos.write(pkt9);
            }
            String cmd = "MAC='" + macLower + "'; DEV=''; "
                    + "for h in /sys/class/hidraw/hidraw*; do "
                    + "if grep -qi \"HID_UNIQ=$MAC\" \"$h/device/uevent\" 2>/dev/null; then "
                    + "DEV=\"/dev/$(basename \"$h\")\"; break; fi; done; "
                    + "[ -n \"$DEV\" ] && dd if='" + pktFile.getAbsolutePath() + "' of=\"$DEV\" bs=9 count=1 2>/dev/null "
                    + "&& echo \"OK:$DEV\" || echo \"MISS:$MAC\"";
            Process proc = new ProcessBuilder(suBin, "-c", cmd).redirectErrorStream(true).start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    out.append(line).append('\n');
                }
            }
            proc.waitFor();
            String res = out.toString().trim();
            if (res.contains("OK:/dev/hidraw")) {
                String dev = res.substring(res.indexOf("OK:") + 3).split("\\s+")[0];
                Log.i(TAG, "HIDRAW_WRITE mac=" + targetMac + " dev=" + dev + " bytes=" + toHex(data8) + " ok=true");
                handler.post(() -> listener.onLog("TX " + tail + " via " + dev + " OK ✓"));
                return true;
            }
            Log.w(TAG, "HIDRAW_WRITE mac=" + targetMac + " failed: " + res);
        } catch (Exception e) {
            Log.w(TAG, "HIDRAW_WRITE exception mac=" + targetMac + ": " + e.getMessage());
        }
        return false;
    }

    private boolean writeGattFallback(byte[] data) {
        if (gatt == null || outputChar == null) {
            return false;
        }
        try {
            int props = outputChar.getProperties();
            int writeType = ((props & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0)
                    ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
            outputChar.setWriteType(writeType);
            outputChar.setValue(data);
            boolean ok = gatt.writeCharacteristic(outputChar);
            Log.i(TAG, "GATT_FALLBACK mac=" + gatt.getDevice().getAddress()
                    + " inst=" + outputChar.getInstanceId()
                    + " bytes=" + toHex(data)
                    + " queued=" + ok);
            return ok;
        } catch (SecurityException e) {
            Log.w(TAG, "writeCharacteristic denied", e);
            return false;
        }
    }

    private static String toHex(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < data.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format("%02X", data[i] & 0xff));
        }
        return sb.toString();
    }

    private void updateStatus(String s, boolean ready) {
        statusText = s;
        listener.onGattStatus(s, ready);
    }

    public static String safeName(BluetoothDevice d) {
        if (d == null) return "Unknown";
        try {
            String n = d.getName();
            return (n != null && !n.isEmpty()) ? n : d.getAddress();
        } catch (SecurityException e) {
            return d.getAddress();
        }
    }
}
