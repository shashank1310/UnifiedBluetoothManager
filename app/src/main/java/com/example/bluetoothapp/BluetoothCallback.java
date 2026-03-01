package com.example.bluetoothapp;

public interface BluetoothCallback {
    void onMessageReceived(String msg);
    void onStatusChanged(String status);
    void onLog(String message);
    void onDeviceFound(String name, String address);
}
