#include "aoa.hpp"
#include "aoa_selection.hpp"
#include <cstring>
#include <algorithm>
#include <setupapi.h>
#include <objbase.h>
#include <vector>

namespace farolink {
static void check(int result, const char* action) {
    if (result < 0) throw UsbError(std::string(action) + ": " + libusb_error_name(result));
}
int negotiate(uint16_t vendor, uint16_t product, bool start) {
    UsbContext context;
    DeviceList devices(context.value);
    check(static_cast<int>(devices.count), "Enumeración USB");
    libusb_device* selected{};
    for (ssize_t i = 0; i < devices.count; ++i) {
        libusb_device_descriptor desc{};
        if (!libusb_get_device_descriptor(devices.value[i], &desc) && desc.idVendor == vendor && desc.idProduct == product) {
            if (selected) throw UsbError("Hay varios teléfonos iguales: conecta solo uno");
            selected = devices.value[i];
        }
    }
    if (!selected) throw UsbError("Teléfono seleccionado no encontrado");
    libusb_device_handle* raw{};
    check(libusb_open(selected, &raw), "Acceso USB: comprueba WinUSB");
    std::unique_ptr<libusb_device_handle, decltype(&libusb_close)> handle(raw, libusb_close);
    unsigned char version[2]{};
    int size = libusb_control_transfer(raw, 0xc0, 51, 0, 0, version, 2, 1500);
    check(size, "Consulta AOA");
    if (size != 2 || version[1] != 0 || (version[0] != 1 && version[0] != 2)) throw UsbError("Versión AOA no admitida");
    if (!start) return version[0];
    const char* strings[] = {"FaroLink", "FaroLink", "Camara privada por USB", "0.2.0", "", "FaroLink"};
    for (uint16_t i = 0; i < 6; ++i) {
        auto* bytes = reinterpret_cast<unsigned char*>(const_cast<char*>(strings[i]));
        auto length = static_cast<uint16_t>(std::strlen(strings[i]) + 1);
        int written = libusb_control_transfer(raw, 0x40, 52, 0, i, bytes, length, 1500);
        check(written, "Identificación AOA");
        if (written != length) throw UsbError("Identificación AOA incompleta");
    }
    check(libusb_control_transfer(raw, 0x40, 53, 0, 0, nullptr, 0, 1500), "Inicio AOA");
    return version[0];
}
Accessory::Accessory() {
    // Discover interface classes only on present WinUSB accessory functions. Never
    // alter their registration or inspect/open the separate ADB interface.
    constexpr GUID standard{0x79d82357, 0xd1a6, 0x4cc3, {0x9f, 0x32, 0x2d, 0x8a, 0xd1, 0x5e, 0x50, 0x07}};
    std::vector<GUID> guids{standard};
    HDEVINFO devices = SetupDiGetClassDevsW(nullptr, L"USB", nullptr, DIGCF_PRESENT | DIGCF_ALLCLASSES);
    if (devices == INVALID_HANDLE_VALUE) throw UsbError("No se pudo enumerar dispositivos USB");
    try { for (DWORD i = 0; ; ++i) {
        SP_DEVINFO_DATA dev{}; dev.cbSize = sizeof(dev);
        if (!SetupDiEnumDeviceInfo(devices, i, &dev)) { if (GetLastError() == ERROR_NO_MORE_ITEMS) break; throw UsbError("Error enumerando dispositivos USB"); }
        wchar_t ids[4096]{}; DWORD type{}, bytes{};
        if (!SetupDiGetDeviceRegistryPropertyW(devices, &dev, SPDRP_HARDWAREID, &type, reinterpret_cast<PBYTE>(ids), sizeof(ids), &bytes) || type != REG_MULTI_SZ || bytes % sizeof(wchar_t)) continue;
        std::vector<std::wstring> hardware;
        if (!selection::parseMulti(ids, bytes / sizeof(wchar_t), hardware)) continue;
        wchar_t service[256]{};
        if (!SetupDiGetDeviceRegistryPropertyW(devices, &dev, SPDRP_SERVICE, &type, reinterpret_cast<PBYTE>(service), sizeof(service) - sizeof(wchar_t), nullptr) || type != REG_SZ || !selection::accessory(hardware, service)) continue;
        HKEY key = SetupDiOpenDevRegKey(devices, &dev, DICS_FLAG_GLOBAL, 0, DIREG_DEV, KEY_READ);
        if (key == INVALID_HANDLE_VALUE) continue;
        wchar_t values[4096]{}; bytes = sizeof(values); type = 0;
        LONG result = RegQueryValueExW(key, L"DeviceInterfaceGUIDs", nullptr, &type, reinterpret_cast<BYTE*>(values), &bytes);
        RegCloseKey(key);
        if (result != ERROR_SUCCESS || type != REG_MULTI_SZ || bytes % sizeof(wchar_t)) continue;
        std::vector<std::wstring> valuesList;
        if (selection::parseMulti(values, bytes / sizeof(wchar_t), valuesList)) selection::addGuids(guids, valuesList);
    } } catch (...) { SetupDiDestroyDeviceInfoList(devices); throw; }
    SetupDiDestroyDeviceInfoList(devices);
    std::vector<std::wstring> paths;
    std::wstring instance;
    for (const GUID& guid : guids) {
    HDEVINFO list = SetupDiGetClassDevsW(&guid, nullptr, nullptr, DIGCF_PRESENT | DIGCF_DEVICEINTERFACE);
    if (list == INVALID_HANDLE_VALUE) throw UsbError("No se pudo enumerar la interfaz WinUSB AOA");
    try {
        for (DWORD i = 0; ; ++i) {
            SP_DEVICE_INTERFACE_DATA iface{}; iface.cbSize = sizeof(iface);
            if (!SetupDiEnumDeviceInterfaces(list, nullptr, &guid, i, &iface)) {
                if (GetLastError() == ERROR_NO_MORE_ITEMS) break;
                throw UsbError("Error enumerando interfaz AOA");
            }
            DWORD needed{};
            SetupDiGetDeviceInterfaceDetailW(list, &iface, nullptr, 0, &needed, nullptr);
            if (GetLastError() != ERROR_INSUFFICIENT_BUFFER || needed > 65536 || needed < sizeof(SP_DEVICE_INTERFACE_DETAIL_DATA_W)) throw UsbError("Ruta AOA inválida");
            std::vector<unsigned char> storage(needed);
            auto detail = reinterpret_cast<SP_DEVICE_INTERFACE_DETAIL_DATA_W*>(storage.data()); detail->cbSize = sizeof(*detail);
            SP_DEVINFO_DATA dev{}; dev.cbSize = sizeof(dev);
            if (!SetupDiGetDeviceInterfaceDetailW(list, &iface, detail, needed, nullptr, &dev)) throw UsbError("No se pudo leer la ruta AOA");
            wchar_t ids[4096]{}; DWORD type{}, bytes{};
            if (!SetupDiGetDeviceRegistryPropertyW(list, &dev, SPDRP_HARDWAREID, &type, reinterpret_cast<PBYTE>(ids), sizeof(ids), &bytes) || type != REG_MULTI_SZ || bytes % sizeof(wchar_t)) continue;
            std::vector<std::wstring> hardware;
            if (!selection::parseMulti(ids, bytes / sizeof(wchar_t), hardware)) continue;
            wchar_t service[256]{};
            if (!SetupDiGetDeviceRegistryPropertyW(list, &dev, SPDRP_SERVICE, &type, reinterpret_cast<PBYTE>(service), sizeof(service) - sizeof(wchar_t), nullptr) || type != REG_SZ || !selection::accessory(hardware, service)) continue;
            wchar_t deviceId[4096]{};
            if (!SetupDiGetDeviceInstanceIdW(list, &dev, deviceId, 4096, nullptr)) throw UsbError("No se pudo verificar la instancia AOA");
            if (!selection::sameInstance(instance, deviceId)) throw UsbError("Conecta un solo accesorio AOA");
            if (instance.empty()) instance = deviceId;
            if (std::none_of(paths.begin(), paths.end(), [&](const std::wstring& path) { return _wcsicmp(path.c_str(), detail->DevicePath) == 0; })) paths.emplace_back(detail->DevicePath);
        }
    } catch (...) { SetupDiDestroyDeviceInfoList(list); throw; }
    SetupDiDestroyDeviceInfoList(list);
    }
    if (paths.empty()) {
        UsbContext context;
        DeviceList devices(context.value);
        check(static_cast<int>(devices.count), "Enumeración AOA");
        for (ssize_t i = 0; i < devices.count; ++i) {
            libusb_device_descriptor desc{};
            if (!libusb_get_device_descriptor(devices.value[i], &desc) && desc.idVendor == 0x18d1 && (desc.idProduct == 0x2d00 || desc.idProduct == 0x2d01))
                throw UsbError("Accesorio AOA detectado, pero falta WinUSB o su identificador de interfaz en Windows");
        }
        throw UsbError("Esperando accesorio AOA");
    }
    std::string lastError;
    auto cleanup = [&] {
        if (readOperation.hEvent) { CloseHandle(readOperation.hEvent); readOperation.hEvent = nullptr; }
        if (usb) { WinUsb_Free(usb); usb = nullptr; }
        if (handle != INVALID_HANDLE_VALUE) { CloseHandle(handle); handle = INVALID_HANDLE_VALUE; }
        input = output = 0;
    };
    const bool opened = selection::tryPaths(paths, [&](const std::wstring& path) {
    try {
        handle = CreateFileW(path.c_str(), GENERIC_READ | GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE, nullptr, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL | FILE_FLAG_OVERLAPPED, nullptr);
        if (handle == INVALID_HANDLE_VALUE) throw UsbError("No se pudo abrir WinUSB AOA: error " + std::to_string(GetLastError()));
        if (!WinUsb_Initialize(handle, &usb)) throw UsbError("No se pudo iniciar WinUSB AOA: error " + std::to_string(GetLastError()));
        USB_INTERFACE_DESCRIPTOR descriptor{};
        if (!WinUsb_QueryInterfaceSettings(usb, 0, &descriptor) || descriptor.bInterfaceNumber != 0) throw UsbError("Interfaz AOA inválida");
        for (UCHAR i = 0; i < descriptor.bNumEndpoints; ++i) {
            WINUSB_PIPE_INFORMATION pipe{};
            if (!WinUsb_QueryPipe(usb, 0, i, &pipe)) throw UsbError("No se pudieron consultar los endpoints AOA");
            if (pipe.PipeType != UsbdPipeTypeBulk) continue;
            if (USB_ENDPOINT_DIRECTION_IN(pipe.PipeId)) input = pipe.PipeId; else output = pipe.PipeId;
        }
        if (!input || !output) throw UsbError("Endpoints AOA ausentes");
        // Keep reads pending between polls: canceling a 64 KiB transfer every 20 ms
        // can discard bytes already received, corrupting the TLS byte stream.
        ULONG readTimeout = 0, writeTimeout = 1000;
        if (!WinUsb_SetPipePolicy(usb, input, PIPE_TRANSFER_TIMEOUT, sizeof(readTimeout), &readTimeout) || !WinUsb_SetPipePolicy(usb, output, PIPE_TRANSFER_TIMEOUT, sizeof(writeTimeout), &writeTimeout)) throw UsbError("No se pudo configurar el tiempo USB");
        readBuffer.resize(16384);
        readOperation.hEvent = CreateEventW(nullptr, TRUE, FALSE, nullptr);
        if (!readOperation.hEvent) throw UsbError("No se pudo crear el evento USB");
        return true;
    } catch (const UsbError& e) { lastError = e.what(); cleanup(); return false; }
      catch (...) { cleanup(); throw; }
    });
    if (!opened) throw UsbError(lastError.empty() ? "No se pudo abrir WinUSB AOA" : lastError);
}
Accessory::~Accessory() {
    if (readPending) {
        CancelIoEx(handle, &readOperation);
        WaitForSingleObject(readOperation.hEvent, INFINITE);
        ULONG ignored{}; WinUsb_GetOverlappedResult(usb, &readOperation, &ignored, FALSE);
    }
    if (readOperation.hEvent) CloseHandle(readOperation.hEvent);
    if (usb) WinUsb_Free(usb);
    if (handle != INVALID_HANDLE_VALUE) CloseHandle(handle);
}
int Accessory::read(unsigned char* data, int size) {
    if (stopped) throw UsbError("USB cancelado");
    if (size < static_cast<int>(readBuffer.size())) throw UsbError("Búfer USB insuficiente");
    if (!readPending) {
        ResetEvent(readOperation.hEvent);
        if (!WinUsb_ReadPipe(usb, input, readBuffer.data(), static_cast<ULONG>(readBuffer.size()), nullptr, &readOperation) && GetLastError() != ERROR_IO_PENDING)
            throw UsbError("Lectura USB falló: error " + std::to_string(GetLastError()));
        readPending = true;
    }
    DWORD status = WaitForSingleObject(readOperation.hEvent, 20);
    if (status == WAIT_TIMEOUT) return 0;
    if (status != WAIT_OBJECT_0) throw UsbError("Error esperando lectura USB");
    ULONG received = 0;
    if (!WinUsb_GetOverlappedResult(usb, &readOperation, &received, FALSE)) { readPending = false; throw UsbError("Lectura USB falló: error " + std::to_string(GetLastError())); }
    readPending = false;
    if (received > readBuffer.size()) throw UsbError("Lectura USB excesiva");
    std::memcpy(data, readBuffer.data(), received);
    return static_cast<int>(received);
}
void Accessory::write(const unsigned char* data, int size) {
    int offset = 0;
    while (offset < size) {
        if (stopped) throw UsbError("USB cancelado");
        ULONG written = 0;
        if (!WinUsb_WritePipe(usb, output, const_cast<unsigned char*>(data + offset), std::min(size - offset, 16384), &written, nullptr)) throw UsbError("Escritura USB falló: error " + std::to_string(GetLastError()));
        if (!written) throw UsbError("Escritura USB sin avance");
        offset += written;
    }
}
}
