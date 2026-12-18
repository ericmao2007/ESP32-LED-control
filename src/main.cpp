#include <Arduino.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLE2902.h>

constexpr uint8_t pins[] = {23, 22, 21, 19, 18, 17, 16, 4, 32, 33, 25, 26, 27, 14, 13};
constexpr size_t count = sizeof(pins) / sizeof(pins[0]);
constexpr char SERVICE[] = "6e400001-b5a3-f393-e0a9-e50e24dcca9e";
constexpr char RX_UUID[] = "6e400002-b5a3-f393-e0a9-e50e24dcca9e";
constexpr char TX_UUID[] = "6e400003-b5a3-f393-e0a9-e50e24dcca9e";
bool states[count] = {};
String usbLine;
BLEServer *server;
BLECharacteristic *statusCharacteristic;
SemaphoreHandle_t stateMutex;
bool connected = false, restartAdvertising = false;
unsigned long lastCommand = 0;

void allOff() {
  for (size_t i = 0; i < count; ++i) {
    states[i] = false;
    digitalWrite(pins[i], LOW);
  }
}
String stateReply() {
  unsigned int mask = 0;
  for (size_t i = 0; i < count; ++i) if (states[i]) mask |= 1U << i;
  return "STATE " + String(mask);
}
String command(const String &line) {
  if (line == "GET") return stateReply();
  if (line == "ALL 0") { allOff(); return stateReply(); }
  int pin, value;
  char extra;
  if (sscanf(line.c_str(), "SET %d %d %c", &pin, &value, &extra) == 2 &&
      (value == 0 || value == 1)) {
    for (size_t i = 0; i < count; ++i) {
      if (pins[i] == pin) {
        states[i] = value;
        digitalWrite(pins[i], value ? HIGH : LOW);
        return stateReply();
      }
    }
  }
  return "ERR invalid_command";
}
void publish(const String &reply) {
  statusCharacteristic->setValue(reply.c_str());
  if (connected) statusCharacteristic->notify();
}
class ServerCallbacks : public BLEServerCallbacks {
  void onConnect(BLEServer *) override {
    xSemaphoreTake(stateMutex, portMAX_DELAY);
    allOff(); connected = true; lastCommand = millis();
    statusCharacteristic->setValue(stateReply().c_str());
    xSemaphoreGive(stateMutex);
  }
  void onDisconnect(BLEServer *) override {
    xSemaphoreTake(stateMutex, portMAX_DELAY);
    connected = false; allOff(); restartAdvertising = true;
    statusCharacteristic->setValue(stateReply().c_str());
    xSemaphoreGive(stateMutex);
  }
};
class CommandCallbacks : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *characteristic) override {
    std::string value = characteristic->getValue();
    xSemaphoreTake(stateMutex, portMAX_DELAY);
    lastCommand = millis();
    // One complete ASCII command per GATT write, at most 20 bytes (default MTU).
    if (value.size() > 20 || value.find('\0') != std::string::npos) {
      publish("ERR invalid_command");
    } else {
      String line(value.c_str()); line.trim(); publish(command(line));
    }
    xSemaphoreGive(stateMutex);
  }
};
void setup() {
  for (uint8_t pin : pins) { digitalWrite(pin, LOW); pinMode(pin, OUTPUT); }
  Serial.begin(115200);
  stateMutex = xSemaphoreCreateMutex();
  BLEDevice::init("ESP32-LED-BLE");
  server = BLEDevice::createServer(); server->setCallbacks(new ServerCallbacks());
  BLEService *service = server->createService(SERVICE);
  statusCharacteristic = service->createCharacteristic(TX_UUID, BLECharacteristic::PROPERTY_READ | BLECharacteristic::PROPERTY_NOTIFY);
  statusCharacteristic->addDescriptor(new BLE2902());
  statusCharacteristic->setValue("STATE 0");
  BLECharacteristic *rx = service->createCharacteristic(RX_UUID, BLECharacteristic::PROPERTY_WRITE);
  rx->setCallbacks(new CommandCallbacks());
  service->start();
  BLEAdvertising *advertising = BLEDevice::getAdvertising();
  advertising->addServiceUUID(SERVICE); advertising->setScanResponse(true);
  advertising->start();
  Serial.println("READY ESP32-LED-BLE / BLE GATT / 15 GPIO / 115200");
}
void loop() {
  xSemaphoreTake(stateMutex, portMAX_DELAY);
  for (int n = 0; n < 128 && Serial.available(); ++n) {
    char c = Serial.read();
    if (c == '\n') {
      String reply = command(usbLine); Serial.println(reply); usbLine = "";
      publish(stateReply());
    } else if (c != '\r') {
      if (usbLine.length() >= 63) usbLine = "!overflow";
      else usbLine += c;
    }
  }
  bool timedOut = connected && millis() - lastCommand > 15000;
  if (timedOut) { allOff(); publish(stateReply()); lastCommand = millis(); }
  bool advertise = restartAdvertising; restartAdvertising = false;
  xSemaphoreGive(stateMutex);
  if (timedOut) server->disconnect(server->getConnId());
  if (advertise) BLEDevice::startAdvertising();
  delay(2);
}
