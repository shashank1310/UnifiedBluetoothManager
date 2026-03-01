package com.example.bluetoothapp;

public interface IBluetoothManager {
    void start(boolean isSender);
    void stop();
    void send(String message);
    void connectToDevice(String address);
    void setListener(BluetoothCallback callback);
}
