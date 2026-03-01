package com.example.bluetoothapp;

import android.Manifest;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final int PERMISSION_REQUEST_CODE = 101;

    private IBluetoothManager bluetoothManager;
    private RadioGroup modeGroup, roleGroup;
    private Button btnStart, btnEnroll, btnAuth, btnYes, btnNo;
    private TextView statusText, logText, incomingRequestText;
    private View senderUi, receiverUi, receiverActionButtons;

    private List<String> deviceNames = new ArrayList<>();
    private List<String> deviceAddresses = new ArrayList<>();
    private AlertDialog deviceDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // UI Bindings
        modeGroup = findViewById(R.id.modeGroup);
        roleGroup = findViewById(R.id.roleGroup);
        btnStart = findViewById(R.id.btnStart);
        btnEnroll = findViewById(R.id.btnEnroll);
        btnAuth = findViewById(R.id.btnAuth);
        btnYes = findViewById(R.id.btnYes);
        btnNo = findViewById(R.id.btnNo);
        statusText = findViewById(R.id.statusText);
        logText = findViewById(R.id.logText);
        incomingRequestText = findViewById(R.id.incomingRequestText);
        senderUi = findViewById(R.id.senderUi);
        receiverUi = findViewById(R.id.receiverUi);
        receiverActionButtons = findViewById(R.id.receiverActionButtons);

        btnStart.setOnClickListener(v -> {
            if (checkPermissions()) {
                startBluetooth();
            } else {
                requestPermissions();
            }
        });

        // Sender specific actions
        btnEnroll.setOnClickListener(v -> {
            if (bluetoothManager != null) {
                log("Sender: Sending ENROLL request");
                bluetoothManager.send("ENROLL");
            }
        });

        btnAuth.setOnClickListener(v -> {
            if (bluetoothManager != null) {
                log("Sender: Sending AUTH request");
                bluetoothManager.send("AUTH");
            }
        });

        // Receiver specific actions
        btnYes.setOnClickListener(v -> {
            if (bluetoothManager != null) {
                log("Receiver: Sending YES response");
                bluetoothManager.send("YES");
                resetReceiverUi();
            }
        });

        btnNo.setOnClickListener(v -> {
            if (bluetoothManager != null) {
                log("Receiver: Sending NO response");
                bluetoothManager.send("NO");
                resetReceiverUi();
            }
        });
    }

    private void startBluetooth() {
        if (bluetoothManager != null) {
            bluetoothManager.stop();
        }

        boolean isClassic = modeGroup.getCheckedRadioButtonId() == R.id.radioClassic;
        boolean isSender = roleGroup.getCheckedRadioButtonId() == R.id.radioSender;

        // Toggle UI based on role
        senderUi.setVisibility(isSender ? View.VISIBLE : View.GONE);
        receiverUi.setVisibility(isSender ? View.GONE : View.VISIBLE);
        resetReceiverUi();

        deviceNames.clear();
        deviceAddresses.clear();

        if (isClassic) {
            bluetoothManager = new ClassicManager(this);
        } else {
            bluetoothManager = new BleManager(this);
        }

        bluetoothManager.setListener(new BluetoothCallback() {
            @Override
            public void onMessageReceived(String msg) {
                runOnUiThread(() -> {
                    if (isSender) {
                        log("Response from Receiver: " + msg);
                    } else {
                        handleIncomingMessage(msg);
                    }
                });
            }

            @Override
            public void onStatusChanged(String status) {
                runOnUiThread(() -> statusText.setText("Status: " + status));
            }

            @Override
            public void onLog(String message) {
                runOnUiThread(() -> log(message));
            }

            @Override
            public void onDeviceFound(String name, String address) {
                runOnUiThread(() -> {
                    if (!deviceAddresses.contains(address)) {
                        deviceNames.add((name != null ? name : "Unknown") + "\n" + address);
                        deviceAddresses.add(address);
                        showDeviceSelectionDialog();
                    }
                });
            }
        });

        bluetoothManager.start(isSender);
    }

    private void showDeviceSelectionDialog() {
        if (deviceDialog != null && deviceDialog.isShowing()) {
            return;
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Select Device to Connect");
        
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, deviceNames);
        builder.setAdapter(adapter, (dialog, which) -> {
            String address = deviceAddresses.get(which);
            log("UI: Selected device " + address);
            bluetoothManager.connectToDevice(address);
        });
        
        builder.setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss());
        
        deviceDialog = builder.create();
        deviceDialog.show();
    }

    private void handleIncomingMessage(String msg) {
        log("Incoming Request: " + msg);
        if (msg.equals("ENROLL") || msg.equals("AUTH")) {
            incomingRequestText.setText("Request: " + msg);
            receiverActionButtons.setVisibility(View.VISIBLE);
        }
    }

    private void resetReceiverUi() {
        incomingRequestText.setText("No Incoming Request");
        receiverActionButtons.setVisibility(View.INVISIBLE);
    }

    private void log(String message) {
        String timestamp = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        logText.append("[" + timestamp + "] " + message + "\n");
    }

    private boolean checkPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                    ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                    ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED;
        } else {
            return ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        }
    }

    private void requestPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ActivityCompat.requestPermissions(this, new String[]{
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE
            }, PERMISSION_REQUEST_CODE);
        } else {
            ActivityCompat.requestPermissions(this, new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION
            }, PERMISSION_REQUEST_CODE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startBluetooth();
            } else {
                Toast.makeText(this, "Permissions denied", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (bluetoothManager != null) {
            bluetoothManager.stop();
        }
    }
}
