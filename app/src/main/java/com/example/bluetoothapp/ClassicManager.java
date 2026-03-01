package com.example.bluetoothapp;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Set;
import java.util.UUID;

public class ClassicManager implements IBluetoothManager {
    private static final String TAG = "UnifiedBT_Classic";
    private static final UUID MY_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static final String NAME = "UnifiedClassicBT";

    private final BluetoothAdapter bluetoothAdapter;
    private BluetoothCallback callback;
    private AcceptThread acceptThread;
    private ConnectThread connectThread;
    private ConnectedThread connectedThread;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // Profiling variables
    private long connectionStartTime = 0;

    public ClassicManager(Context context) {
        this.bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
    }

    @Override
    public void setListener(BluetoothCallback callback) {
        this.callback = callback;
    }

    @SuppressLint("MissingPermission")
    @Override
    public void start(boolean isSender) {
        stop(); 
        log("Lifecycle: Starting framework (isSender: " + isSender + ")");
        if (isSender) {
            Set<BluetoothDevice> pairedDevices = bluetoothAdapter.getBondedDevices();
            log("Scan: Found " + pairedDevices.size() + " paired devices.");
            for (BluetoothDevice device : pairedDevices) {
                if (callback != null) callback.onDeviceFound(device.getName(), device.getAddress());
            }
        } else {
            log("Lifecycle: Opening Server Socket...");
            acceptThread = new AcceptThread();
            acceptThread.start();
            notifyStatus("Waiting...");
        }
    }

    @SuppressLint("MissingPermission")
    @Override
    public void connectToDevice(String address) {
        BluetoothDevice device = bluetoothAdapter.getRemoteDevice(address);
        log("Conn: Attempting to connect to " + device.getName());
        
        // Start profiling connection time
        connectionStartTime = System.currentTimeMillis();
        log("[PROFILING] Connection started at: " + connectionStartTime);
        
        connectThread = new ConnectThread(device);
        connectThread.start();
    }

    @Override
    public void stop() {
        log("Lifecycle: Stopping all threads...");
        if (acceptThread != null) { acceptThread.cancel(); acceptThread = null; }
        if (connectThread != null) { connectThread.cancel(); connectThread = null; }
        if (connectedThread != null) { connectedThread.cancel(); connectedThread = null; }
    }

    @Override
    public void send(String message) {
        if (connectedThread != null) {
            // Profiling message send start
            log("[PROFILING] Message '" + message + "' sending at: " + System.currentTimeMillis());
            log("Data: Sending -> " + message);
            connectedThread.write(message.getBytes());
        } else {
            log("Error: Not connected.");
        }
    }

    private void log(String msg) {
        String taggedMsg = "[" + TAG + "] " + msg;
        Log.d(TAG, taggedMsg);
        handler.post(() -> { if (callback != null) callback.onLog(taggedMsg); });
    }

    private void notifyStatus(String status) {
        handler.post(() -> { if (callback != null) callback.onStatusChanged(status); });
    }

    private class AcceptThread extends Thread {
        private final BluetoothServerSocket serverSocket;

        @SuppressLint("MissingPermission")
        public AcceptThread() {
            BluetoothServerSocket tmp = null;
            try {
                tmp = bluetoothAdapter.listenUsingRfcommWithServiceRecord(NAME, MY_UUID);
            } catch (IOException e) {
                log("Error: Server Socket failed: " + e.getMessage());
            }
            serverSocket = tmp;
        }

        public void run() {
            BluetoothSocket socket = null;
            while (true) {
                try {
                    if (serverSocket == null) break;
                    socket = serverSocket.accept();
                } catch (IOException e) { break; }
                if (socket != null) {
                    log("Server: Connection accepted.");
                    manageConnectedSocket(socket);
                    try { serverSocket.close(); } catch (IOException e) {}
                    break;
                }
            }
        }

        public void cancel() {
            try { if (serverSocket != null) serverSocket.close(); } catch (IOException e) {}
        }
    }

    private class ConnectThread extends Thread {
        private final BluetoothSocket socket;

        @SuppressLint("MissingPermission")
        public ConnectThread(BluetoothDevice device) {
            BluetoothSocket tmp = null;
            try {
                tmp = device.createRfcommSocketToServiceRecord(MY_UUID);
            } catch (IOException e) {
                log("Error: Socket creation failed.");
            }
            socket = tmp;
        }

        @SuppressLint("MissingPermission")
        public void run() {
            if (socket == null) return;
            bluetoothAdapter.cancelDiscovery();
            try {
                socket.connect();
                log("Conn: Connection established.");
                manageConnectedSocket(socket);
            } catch (IOException connectException) {
                log("Error: connect() failed: " + connectException.getMessage());
                try { socket.close(); } catch (IOException closeException) {}
                notifyStatus("Connection failed");
            }
        }

        public void cancel() {
            try { if (socket != null) socket.close(); } catch (IOException e) {}
        }
    }

    private synchronized void manageConnectedSocket(BluetoothSocket socket) {
        connectedThread = new ConnectedThread(socket);
        connectedThread.start();
        notifyStatus("Connected");
        
        // Finalize connection profiling
        long currentTime = System.currentTimeMillis();
        long totalTime = currentTime - connectionStartTime;
        log("[PROFILING] Connection ready at: " + currentTime + ". Total time: " + totalTime + " ms");
    }

    private class ConnectedThread extends Thread {
        private final BluetoothSocket socket;
        private final InputStream inputStream;
        private final OutputStream outputStream;

        public ConnectedThread(BluetoothSocket socket) {
            this.socket = socket;
            InputStream tmpIn = null;
            OutputStream tmpOut = null;
            try {
                tmpIn = socket.getInputStream();
                tmpOut = socket.getOutputStream();
            } catch (IOException e) {}
            inputStream = tmpIn;
            outputStream = tmpOut;
        }

        public void run() {
            byte[] buffer = new byte[1024];
            int bytes;
            while (true) {
                try {
                    if (inputStream == null) break;
                    bytes = inputStream.read(buffer);
                    if (bytes == -1) throw new IOException("Socket closed");
                    
                    long receiveTime = System.currentTimeMillis();
                    String msg = new String(buffer, 0, bytes);
                    log("[PROFILING] Message '" + msg + "' received at: " + receiveTime);

                    log("Data: Received <- " + msg);
                    handler.post(() -> { if (callback != null) callback.onMessageReceived(msg); });
                } catch (IOException e) {
                    log("Conn: Disconnected.");
                    notifyStatus("Disconnected");
                    break;
                }
            }
        }

        public void write(byte[] bytes) {
            try {
                if (outputStream != null) {
                    outputStream.write(bytes);
                    outputStream.flush();
                }
            } catch (IOException e) {}
        }

        public void cancel() {
            try { if (socket != null) socket.close(); } catch (IOException e) {}
        }
    }
}
