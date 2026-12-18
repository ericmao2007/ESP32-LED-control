package com.eric.leds;

import android.Manifest;
import android.app.*;
import android.os.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.location.LocationManager;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;


public class MainActivity extends Activity {
    static final int[] PINS = {23,22,21,19,18,17,16,4,32,33,25,26,27,14,13};
    static final UUID SERVICE = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
    static final UUID RX = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    static final UUID TX = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    final Handler ui = new Handler(Looper.getMainLooper());
    final Button[] lights = new Button[PINS.length];
    final int BG = Color.rgb(12,20,32), PANEL = Color.rgb(27,40,57), GREEN = Color.rgb(68,225,161);
    BluetoothAdapter adapter;
    BluetoothGatt gatt;
    BluetoothGattCharacteristic commandCharacteristic;
    BluetoothLeScanner scanner;
    ScanCallback scanCallback;
    AlertDialog scanDialog;
    final List<BluetoothDevice> found = new ArrayList<>();
    ArrayAdapter<String> scanList;
    boolean writing = false, subscribed = false;
    long commandSequence = 0;
    volatile long generation = 0;
    volatile long lastReply = 0;
    boolean ready = false, pending = false;
    int mask = 0;
    TextView status, counter;
    Button connect, off;
    final Runnable heartbeat = new Runnable() {
        public void run() {
            if (gatt != null && ready) {
                if (System.currentTimeMillis() - lastReply > 12000) disconnect("Connection timed out. Please reconnect.");
                else if (!pending && !writing) send("GET");
            }
            ui.postDelayed(this, 3000);
        }
    };
    int dp(int value) { return (int)(value * getResources().getDisplayMetrics().density); }
    GradientDrawable shape(int color) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(18)); return d;
    }
    TextView text(String value, int size, int color) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(size); t.setTextColor(color); t.setPadding(0,dp(6),0,dp(6)); return t;
    }
    Button button(String title) {
        Button b = new Button(this); b.setText(title); b.setTextColor(Color.WHITE); b.setTextSize(16); b.setAllCaps(false);
        b.setBackground(shape(PANEL)); return b;
    }
    void add(LinearLayout parent, View v, int height) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, height < 0 ? height : dp(height));
        p.setMargins(0,dp(6),0,dp(6)); parent.addView(v,p);
    }
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        LinearLayout root = new LinearLayout(this); root.setOrientation(1); root.setPadding(dp(22),dp(12),dp(22),dp(12)); root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v,insets)-> {
            root.setPadding(dp(22),dp(12)+insets.getSystemWindowInsetTop(),dp(22),dp(12)+insets.getSystemWindowInsetBottom()); return insets;
        });
        setContentView(root); root.requestApplyInsets();
        TextView title = text("ESP32 LED Control",32,Color.WHITE); title.setTypeface(null,Typeface.BOLD); add(root,title,-2);
        add(root,text("Bluetooth LE · 15 LED channels",14,Color.LTGRAY),-2);
        status = text("Disconnected · Tap Scan. No pairing needed.",14,GREEN); add(root,status,-2);
        LinearLayout actions = new LinearLayout(this);
        connect = button("Connect"); Button settings = button("Bluetooth settings");
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0,dp(50),1); half.setMargins(dp(3),0,dp(3),0);
        actions.addView(connect,half); actions.addView(settings,new LinearLayout.LayoutParams(half)); add(root,actions,50);
        settings.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        connect.setOnClickListener(v -> { if(gatt != null) disconnect("Disconnected. All LEDs will turn off."); else chooseDevice(); });
        counter = text("Waiting for device status",15,Color.WHITE); add(root,counter,-2);
        ScrollView scroll = new ScrollView(this); LinearLayout grid = new LinearLayout(this); grid.setOrientation(1); scroll.addView(grid);
        for(int row = 0; row < (PINS.length+1)/2; row++) {
            LinearLayout line = new LinearLayout(this);
            for(int col=0;col<2;col++) {
                int index = row*2+col;
                if(index>=PINS.length) { View space=new View(this); line.addView(space,new LinearLayout.LayoutParams(0,dp(74),1)); break; }
                Button b = button("GPIO " + PINS[index] + "\nDisconnected"); lights[index]=b;
                LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0,dp(74),1); cell.setMargins(dp(4),dp(4),dp(4),dp(4)); line.addView(b,cell);
                b.setOnClickListener(v -> { if(ready && !pending && !writing) { pending=true; render(); send("SET " + PINS[index] + " " + (((mask & (1<<index))==0)?1:0)); } });
            }
            grid.addView(line);
        }
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        off=button("All off"); add(root,off,52);
        off.setOnClickListener(v -> { if(ready) { pending=true; render(); send("ALL 0"); } });
        add(root,text("Tap an LED to toggle it. LEDs turn off on disconnect.\nStatus is confirmed by the ESP32.",12,Color.LTGRAY),-2);
        BluetoothManager manager=(BluetoothManager)getSystemService(BLUETOOTH_SERVICE); adapter=manager.getAdapter();
        render(); ui.post(heartbeat);
    }
    void render() {
        connect.setText(gatt == null ? "Scan" : "Disconnect");
        counter.setText(ready ? Integer.bitCount(mask)+" / 15 LEDs on" : "Waiting for device status");
        for(int i=0;i<PINS.length;i++) {
            boolean on=ready && (mask & (1<<i))!=0;
            lights[i].setEnabled(ready && !pending && !writing); lights[i].setAlpha(ready?1f:0.45f);
            lights[i].setText("GPIO "+PINS[i]+"\n"+(ready?(on?"● ON":"○ OFF"):"Disconnected"));
            lights[i].setBackground(shape(on?GREEN:PANEL)); lights[i].setTextColor(on?BG:Color.WHITE);
        }
        off.setEnabled(ready && !pending && !writing);
    }
    void chooseDevice() {
        if(adapter==null) { status.setText("This phone does not support Bluetooth LE."); return; }
        String[] permissions = Build.VERSION.SDK_INT>=31
            ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}
            : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        for(String permission:permissions) {
            if(checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED) {
                requestPermissions(permissions,100); return;
            }
        }
        if(!adapter.isEnabled()) { startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); return; }
        if(Build.VERSION.SDK_INT<31) {
            LocationManager location=(LocationManager)getSystemService(LOCATION_SERVICE);
            if(!location.isProviderEnabled(LocationManager.GPS_PROVIDER) && !location.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                new AlertDialog.Builder(this).setMessage("On Android 11 or earlier, turn on Location to scan for BLE devices.")
                    .setPositiveButton("Location settings",(d,w)->startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
                    .setNegativeButton("Cancel",null).show(); return;
            }
        }
        stopScan(); found.clear();
        scanner=adapter.getBluetoothLeScanner();
        if(scanner==null) { status.setText("Cannot start BLE scanning. Check Bluetooth."); return; }
        scanList=new ArrayAdapter<>(this,android.R.layout.simple_list_item_1);
        scanDialog=new AlertDialog.Builder(this).setTitle("Scanning for ESP32-LED-BLE…")
            .setAdapter(scanList,(d,index)->{ BluetoothDevice device=found.get(index); stopScan(); connectTo(device); })
            .setNegativeButton("Cancel",null).create();
        scanDialog.setOnDismissListener(d->stopScan()); scanDialog.show();
        final long token=++generation;
        scanCallback=new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult result) {
                ui.post(()->{
                    if(token!=generation || scanCallback==null) return;
                    BluetoothDevice device=result.getDevice();
                    if(!found.contains(device)) {
                        found.add(device);
                        String name=result.getScanRecord()==null?null:result.getScanRecord().getDeviceName();
                        scanList.add((name==null?"ESP32 BLE":name)+"\n"+device.getAddress());
                    }
                });
            }
            @Override public void onScanFailed(int error) {
                ui.post(()->{if(token==generation) { stopScan(); status.setText("BLE scan failed: "+error+". Please try again."); if(scanDialog!=null) scanDialog.dismiss(); }});
            }
        };
        try {
            scanner.startScan(Collections.singletonList(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE)).build()),
                new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),scanCallback);
            status.setText("Scanning for nearby ESP32 BLE devices…");
            ui.postDelayed(()->{
                if(token==generation && scanCallback!=null) {
                    stopScan();
                    if(scanDialog!=null && scanDialog.isShowing()) scanDialog.setTitle(found.isEmpty()?"No devices found. Check power and try again.":"Select an ESP32 BLE device");
                    status.setText(found.isEmpty()?"No ESP32 found. Check power and scan again.":"Scan complete. Select a device.");
                }
            },10000);
        } catch(SecurityException | IllegalStateException e) { stopScan(); scanDialog.dismiss(); status.setText("Cannot scan. Check Bluetooth and permissions."); }
    }
    void stopScan() {
        if(scanner!=null && scanCallback!=null) {
            try { scanner.stopScan(scanCallback); } catch(SecurityException | IllegalStateException ignored) {}
        }
        scanCallback=null;
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(code,permissions,results);
        if(code!=100) return;
        for(int result:results) if(result!=PackageManager.PERMISSION_GRANTED) {
            status.setText(Build.VERSION.SDK_INT>=31?"Allow the Nearby devices permission to connect.":"Allow Location permission to scan for BLE devices."); return;
        }
        if(results.length>0) chooseDevice();
    }
    void connectTo(BluetoothDevice device) {
        disconnect("Connecting to ESP32 BLE…");
        final long token=generation;
        BluetoothGattCallback callback=new BluetoothGattCallback() {
            void post(BluetoothGatt source,Runnable action) {
                ui.post(()->{if(generation==token && gatt==source) action.run();});
            }
            @Override public void onConnectionStateChange(BluetoothGatt source,int result,int newState) {
                post(source,()->{
                    if(result!=BluetoothGatt.GATT_SUCCESS || newState==BluetoothProfile.STATE_DISCONNECTED) {
                        disconnect("BLE disconnected. Scan again to reconnect.");
                    } else if(newState==BluetoothProfile.STATE_CONNECTED) {
                        status.setText("Connected. Discovering BLE services…");
                        if(!source.discoverServices()) disconnect("Could not discover BLE services.");
                    }
                });
            }
            @Override public void onServicesDiscovered(BluetoothGatt source,int result) {
                post(source,()->{
                    BluetoothGattService service=source.getService(SERVICE);
                    if(result!=BluetoothGatt.GATT_SUCCESS || service==null) { disconnect("This device does not support LED control."); return; }
                    commandCharacteristic=service.getCharacteristic(RX);
                    BluetoothGattCharacteristic state=service.getCharacteristic(TX);
                    BluetoothGattDescriptor descriptor=state==null?null:state.getDescriptor(CCCD);
                    if(commandCharacteristic==null || descriptor==null || !source.setCharacteristicNotification(state,true)) {
                        disconnect("BLE characteristics or notifications unavailable."); return;
                    }
                    boolean accepted;
                    if(Build.VERSION.SDK_INT>=33) accepted=source.writeDescriptor(descriptor,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)==BluetoothStatusCodes.SUCCESS;
                    else { descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE); accepted=source.writeDescriptor(descriptor); }
                    if(!accepted) disconnect("Could not subscribe to BLE status notifications.");
                });
            }
            @Override public void onDescriptorWrite(BluetoothGatt source,BluetoothGattDescriptor descriptor,int result) {
                post(source,()->{
                    if(result!=BluetoothGatt.GATT_SUCCESS) { disconnect("BLE notification subscription failed."); return; }
                    subscribed=true; send("GET");
                });
            }
            @Override public void onCharacteristicChanged(BluetoothGatt source,BluetoothGattCharacteristic characteristic,byte[] value) {
                final String reply=new String(value,StandardCharsets.US_ASCII).trim();
                if(TX.equals(characteristic.getUuid())) post(source,()->handleReply(reply));
            }
            @Override public void onCharacteristicChanged(BluetoothGatt source,BluetoothGattCharacteristic characteristic) {
                if(Build.VERSION.SDK_INT<33) onCharacteristicChanged(source,characteristic,characteristic.getValue());
            }
            @Override public void onCharacteristicWrite(BluetoothGatt source,BluetoothGattCharacteristic characteristic,int result) {
                post(source,()->{
                    writing=false;
                    if(result!=BluetoothGatt.GATT_SUCCESS) disconnect("BLE command write failed.");
                    else render();
                });
            }
        };
        try {
            gatt=device.connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE); render();
            if(gatt==null) { disconnect("Could not create a BLE connection."); return; }
            ui.postDelayed(()->{if(generation==token && !ready) disconnect("BLE connection timed out. Please scan again.");},12000);
        } catch(SecurityException e) { disconnect("Cannot connect. Check Bluetooth permissions."); }
    }
    void handleReply(String line) {
        if(line.startsWith("STATE ")) {
            try {
                int received=Integer.parseInt(line.substring(6)); if(received<0 || received>=32768) throw new NumberFormatException();
                mask=received; ready=true; pending=false; lastReply=System.currentTimeMillis(); status.setText("● BLE connected · Tap an LED to control it"); render();
            } catch(NumberFormatException e) { disconnect("The device returned an invalid status."); }
        } else if(line.startsWith("ERR")) { disconnect("The device rejected the command. Please reconnect."); }
    }
    void send(String command) {
        if(gatt==null || commandCharacteristic==null || !subscribed || writing) return;
        final long token=generation;
        final long sequence=++commandSequence;
        byte[] value=command.getBytes(StandardCharsets.US_ASCII);
        writing=true; pending=true; render();
        try {
            boolean accepted;
            if(Build.VERSION.SDK_INT>=33) accepted=gatt.writeCharacteristic(commandCharacteristic,value,BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)==BluetoothStatusCodes.SUCCESS;
            else {
                commandCharacteristic.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                commandCharacteristic.setValue(value); accepted=gatt.writeCharacteristic(commandCharacteristic);
            }
            if(!accepted) { disconnect("Could not send the BLE command. Please reconnect."); return; }
            ui.postDelayed(()->{if(generation==token && commandSequence==sequence && (pending || writing)) disconnect("Device response timed out. Please reconnect.");},2500);
        } catch(SecurityException | IllegalStateException e) { disconnect("BLE send failed. Check Bluetooth."); }
    }
    void disconnect(String message) {
        generation++; stopScan();
        BluetoothGatt old=gatt; gatt=null; commandCharacteristic=null;
        ready=false; pending=false; writing=false; subscribed=false; mask=0;
        if(old!=null) {
            try { old.disconnect(); old.close(); } catch(SecurityException ignored) {}
        }
        status.setText(message); render();
    }
    @Override protected void onStop() {
        super.onStop();
        if(scanDialog!=null) scanDialog.dismiss();
        disconnect("Disconnected · Tap Scan. No pairing needed.");
    }
    @Override protected void onDestroy() { ui.removeCallbacksAndMessages(null); super.onDestroy(); }
}
