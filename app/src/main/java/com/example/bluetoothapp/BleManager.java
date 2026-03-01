package com.example.bluetoothapp;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.UUID;

public class BleManager implements IBluetoothManager {
    private static final String TAG = "UnifiedBT_BLE";
    
    // Using distinct 128-bit UUIDs for BLE to avoid conflicts with Classic BT SPP profile
    private static final UUID SERVICE_UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID CHARACTERISTIC_UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final Context context;
    private BluetoothCallback callback;
    private final BluetoothAdapter bluetoothAdapter;
    private BluetoothLeScanner scanner;
    private BluetoothGatt bluetoothGatt;
    private BluetoothGattServer gattServer;
    private BluetoothLeAdvertiser advertiser;
    private BluetoothGattCharacteristic clientCharacteristic;
    private BluetoothGattCharacteristic serverCharacteristic;
    private BluetoothDevice connectedRemoteDevice;
    private boolean isReadyToWrite = false;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // Profiling variables
    private long connectionStartTime = 0;

    public BleManager(Context context) {
        this.context = context;
        BluetoothManager bm = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        this.bluetoothAdapter = bm.getAdapter();
    }

    @Override
    public void setListener(BluetoothCallback callback) {
        this.callback = callback;
    }

    @SuppressLint("MissingPermission")
    @Override
    public void start(boolean isSender) {
        stop();
        if (isSender) {
            log("Lifecycle: Starting SENDER (Central)");
            this.scanner = bluetoothAdapter.getBluetoothLeScanner();
            startScan();
        } else {
            log("Lifecycle: Starting RECEIVER (Peripheral)");
            this.advertiser = bluetoothAdapter.getBluetoothLeAdvertiser();
            startAdvertising();
            startServer();
        }
    }

    @SuppressLint("MissingPermission")
    @Override
    public void connectToDevice(String address) {
        if (scanner != null) {
            log("Scan: Stopping scanner for connection.");
            scanner.stopScan(scanCallback);
        }
        BluetoothDevice device = bluetoothAdapter.getRemoteDevice(address);
        log("Conn: Initiating link to " + address);
        isReadyToWrite = false;
        
        // Start profiling connection time
        connectionStartTime = System.currentTimeMillis();
        log("[PROFILING] Connection started at: " + connectionStartTime);
        
        bluetoothGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        notifyStatus("Connecting...");
    }

    @SuppressLint("MissingPermission")
    @Override
    public void stop() {
        log("Lifecycle: Stopping framework operations.");
        if (scanner != null) {
            try { scanner.stopScan(scanCallback); } catch (Exception ignored) {}
            scanner = null;
        }
        if (bluetoothGatt != null) {
            bluetoothGatt.disconnect();
            bluetoothGatt.close();
            bluetoothGatt = null;
        }
        if (advertiser != null) {
            try { advertiser.stopAdvertising(advertiseCallback); } catch (Exception ignored) {}
            advertiser = null;
        }
        if (gattServer != null) {
            gattServer.close();
            gattServer = null;
        }
        connectedRemoteDevice = null;
        isReadyToWrite = false;
    }

    @SuppressLint("MissingPermission")
    @Override
    public void send(String message) {
        if (!isReadyToWrite) {
            log("Error: Handshake incomplete. Current State: " + (bluetoothGatt == null ? "Disconnected" : "Negotiating"));
            return;
        }

        // Profiling message send start
        log("[PROFILING] Message '" + message + "' sending at: " + System.currentTimeMillis());

        byte[] value = message.getBytes(StandardCharsets.UTF_8);
        if (bluetoothGatt != null && clientCharacteristic != null) {
            log("Data: Sender writing -> " + message);
            clientCharacteristic.setValue(value);
            clientCharacteristic.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            boolean success = bluetoothGatt.writeCharacteristic(clientCharacteristic);
            if (!success) log("Error: Write call rejected by local stack.");
        } else if (gattServer != null && serverCharacteristic != null && connectedRemoteDevice != null) {
            log("Data: Receiver notifying -> " + message);
            serverCharacteristic.setValue(value);
            gattServer.notifyCharacteristicChanged(connectedRemoteDevice, serverCharacteristic, false);
        } else {
            log("Error: Connection lost or characteristic missing.");
        }
    }

    @SuppressLint("MissingPermission")
    private void startScan() {
        log("Scan: Looking for Service " + SERVICE_UUID);
        ScanFilter filter = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE_UUID)).build();
        ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        if (scanner != null) {
            scanner.startScan(Collections.singletonList(filter), settings, scanCallback);
            notifyStatus("Scanning...");
        }
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            BluetoothDevice device = result.getDevice();
            log("ScanFound: " + device.getAddress() + " (" + (device.getName() != null ? device.getName() : "Unknown") + ")");
            handler.post(() -> {
                if (callback != null) callback.onDeviceFound(device.getName(), device.getAddress());
            });
        }
    };

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            log("onConnectionStateChange status: " + status + " newState: " + newState);
            if (status != BluetoothGatt.GATT_SUCCESS) {
                log("Error: Connection event failed with status " + status);
                stop();
                return;
            }

            if (newState == BluetoothProfile.STATE_CONNECTED) {
                log("Client: Link Established. Requesting MTU...");
                gatt.requestMtu(512);
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                log("Client: Link Terminated.");
                isReadyToWrite = false;
                notifyStatus("Disconnected");
            }
        }

        @SuppressLint("MissingPermission")
        @Override
        public void onMtuChanged(BluetoothGatt gatt, int mtu, int status) {
            log("Client: MTU changed to " + mtu + " status=" + status);
            gatt.discoverServices();
        }

        @SuppressLint("MissingPermission")
        @Override
        public void onServicesDiscovered(BluetoothGatt gatt, int status) {
            log("Client: onServicesDiscovered status=" + status);
            if (status == BluetoothGatt.GATT_SUCCESS) {
                BluetoothGattService service = gatt.getService(SERVICE_UUID);
                if (service != null) {
                    clientCharacteristic = service.getCharacteristic(CHARACTERISTIC_UUID);
                    if (clientCharacteristic != null) {
                        log("Client: Service/Char found. Enabling Notifications...");
                        gatt.setCharacteristicNotification(clientCharacteristic, true);
                        BluetoothGattDescriptor descriptor = clientCharacteristic.getDescriptor(CCCD_UUID);
                        if (descriptor != null) {
                            descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                            boolean success = gatt.writeDescriptor(descriptor);
                            if (!success) {
                                log("Warning: writeDescriptor failed immediately.");
                                markReady();
                            }
                        } else {
                            log("Warning: CCCD Descriptor not found.");
                            markReady();
                        }
                    }
                }
            }
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt gatt, BluetoothGattDescriptor descriptor, int status) {
            log("Client: onDescriptorWrite status: " + status + ". READY.");
            markReady();
        }

        private void markReady() {
            isReadyToWrite = true;
            notifyStatus("Connected");
            long currentTime = System.currentTimeMillis();
            long totalTime = currentTime - connectionStartTime;
            log("Client: HANDSHAKE COMPLETE. READY.");
            log("[PROFILING] Total Connection Time: " + totalTime + " ms");
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic) {
            long receiveTime = System.currentTimeMillis();
            String msg = new String(characteristic.getValue(), StandardCharsets.UTF_8);
            log("[PROFILING] Message '" + msg + "' received at: " + receiveTime);
            log("Data: Sender Received Notification <- " + msg);
            handler.post(() -> { if (callback != null) callback.onMessageReceived(msg); });
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) log("Error: Write failed status=" + status);
            else log("Data: Write success confirmed.");
        }
    };

    @SuppressLint("MissingPermission")
    private void startAdvertising() {
        log("Adv: Starting for UUID " + SERVICE_UUID);
        AdvertiseSettings settings = new AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setConnectable(true)
                .build();
        
        AdvertiseData data = new AdvertiseData.Builder()
                .addServiceUuid(new ParcelUuid(SERVICE_UUID))
                .setIncludeDeviceName(false) 
                .build();

        AdvertiseData scanResponse = new AdvertiseData.Builder()
                .setIncludeDeviceName(true)
                .build();

        if (advertiser != null) {
            advertiser.startAdvertising(settings, data, scanResponse, advertiseCallback);
            notifyStatus("Advertising...");
        }
    }

    private final AdvertiseCallback advertiseCallback = new AdvertiseCallback() {
        @Override
        public void onStartSuccess(AdvertiseSettings settingsInEffect) { log("Adv: Started successfully."); }
        @Override
        public void onStartFailure(int errorCode) { log("Error: Adv failed code=" + errorCode); }
    };

    @SuppressLint("MissingPermission")
    private void startServer() {
        log("Server: Opening GATT Server...");
        BluetoothManager bm = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        gattServer = bm.openGattServer(context, gattServerCallback);
        BluetoothGattService service = new BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY);
        serverCharacteristic = new BluetoothGattCharacteristic(
                CHARACTERISTIC_UUID,
                BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_WRITE | BluetoothGattCharacteristic.PERMISSION_READ);
        
        BluetoothGattDescriptor gattDescriptor = new BluetoothGattDescriptor(CCCD_UUID, BluetoothGattDescriptor.PERMISSION_WRITE | BluetoothGattDescriptor.PERMISSION_READ);
        serverCharacteristic.addDescriptor(gattDescriptor);
        
        service.addCharacteristic(serverCharacteristic);
        gattServer.addService(service);
        log("Server: GATT Configuration Ready.");
    }

    private final BluetoothGattServerCallback gattServerCallback = new BluetoothGattServerCallback() {
        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            log("Server: Connection Change device=" + device.getAddress() + " newState=" + newState);
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedRemoteDevice = device;
                isReadyToWrite = true;
                notifyStatus("Connected");
            } else {
                connectedRemoteDevice = null;
                isReadyToWrite = false;
                notifyStatus("Disconnected");
            }
        }

        @SuppressLint("MissingPermission")
        @Override
        public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId, BluetoothGattCharacteristic characteristic, boolean preparedWrite, boolean responseNeeded, int offset, byte[] value) {
            long receiveTime = System.currentTimeMillis();
            String msg = new String(value, StandardCharsets.UTF_8);
            log("[PROFILING] Message '" + msg + "' received at: " + receiveTime);
            log("Server: Received Write <- " + msg);
            handler.post(() -> { if (callback != null) callback.onMessageReceived(msg); });
            if (responseNeeded) gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value);
        }

        @SuppressLint("MissingPermission")
        @Override
        public void onDescriptorWriteRequest(BluetoothDevice device, int requestId, BluetoothGattDescriptor descriptor, boolean preparedWrite, boolean responseNeeded, int offset, byte[] value) {
            log("Server: Descriptor Write (CCCD)");
            if (responseNeeded) {
                gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value);
            }
        }
    };

    private void log(String msg) {
        String taggedMsg = "[" + TAG + "] " + msg;
        Log.d(TAG, taggedMsg);
        handler.post(() -> { if (callback != null) callback.onLog(taggedMsg); });
    }

    private void notifyStatus(String status) {
        handler.post(() -> { if (callback != null) callback.onStatusChanged(status); });
    }
}
