#pragma once
#include <libusb.h>
#include <atomic>
#include <cstdint>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>
#include <windows.h>
#include <winusb.h>

namespace farolink {
class UsbError : public std::runtime_error { using std::runtime_error::runtime_error; };
struct UsbContext {
    libusb_context* value{};
    UsbContext() { if (libusb_init(&value) < 0) throw UsbError("No se pudo iniciar libusb"); }
    ~UsbContext() { libusb_exit(value); }
};
struct DeviceList {
    libusb_device** value{};
    ssize_t count;
    explicit DeviceList(libusb_context* ctx) : count(libusb_get_device_list(ctx, &value)) {}
    ~DeviceList() { if (value) libusb_free_device_list(value, 1); }
};
// Only probe the explicitly selected vendor/product. Never claim ADB's interface.
int negotiate(uint16_t vendor, uint16_t product, bool start);
// One line per USB device: vendor, product, description, manufacturer, driver service (tab separated).
std::string listUsbDevices();
// One line per accessory function: service, problem code, restart pending, INF, provider, valid interface GUIDs (tab separated).
std::string accessoryStatus(bool includeDisconnected = false);
class Accessory {
    HANDLE handle{INVALID_HANDLE_VALUE};
    WINUSB_INTERFACE_HANDLE usb{};
    OVERLAPPED readOperation{};
    std::vector<unsigned char> readBuffer;
    bool readPending{false};
    unsigned char input{}, output{};
    std::atomic<bool> stopped{false};
public:
    Accessory();
    ~Accessory();
    int read(unsigned char* data, int size);
    void write(const unsigned char* data, int size);
    void cancel() { stopped.store(true); if (handle != INVALID_HANDLE_VALUE) CancelIoEx(handle, nullptr); }
};
}
