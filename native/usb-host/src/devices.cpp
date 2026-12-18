#include "aoa.hpp"
#include "usb_topology.hpp"
#include <cstdio>
#include <cstdlib>
#include <cwchar>
#include <cwctype>
#include <setupapi.h>
#include <cfgmgr32.h>

namespace farolink {
static std::string utf8(const std::wstring& text) {
    if (text.empty()) return {};
    int size = WideCharToMultiByte(CP_UTF8, 0, text.data(), static_cast<int>(text.size()), nullptr, 0, nullptr, nullptr);
    if (size <= 0) return {};
    std::string result(static_cast<size_t>(size), '\0');
    WideCharToMultiByte(CP_UTF8, 0, text.data(), static_cast<int>(text.size()), result.data(), size, nullptr, nullptr);
    for (char& c : result) if (c == '\t' || c == '\n' || c == '\r') c = ' ';
    return result;
}
// Reads a registry property without opening the device, so it works for any driver.
static std::string property(HDEVINFO list, SP_DEVINFO_DATA& device, DWORD key) {
    wchar_t buffer[512]{};
    DWORD type{};
    if (!SetupDiGetDeviceRegistryPropertyW(list, &device, key, &type, reinterpret_cast<PBYTE>(buffer), sizeof(buffer) - sizeof(wchar_t), nullptr)) return {};
    return utf8(buffer);
}
std::string listUsbDevices() {
    HDEVINFO list = SetupDiGetClassDevsW(nullptr, L"USB", nullptr, DIGCF_PRESENT | DIGCF_ALLCLASSES);
    if (list == INVALID_HANDLE_VALUE) throw UsbError("No se pudo enumerar los dispositivos USB");
    std::string output;
    try {
        for (DWORD i = 0; ; ++i) {
            SP_DEVINFO_DATA device{}; device.cbSize = sizeof(device);
            if (!SetupDiEnumDeviceInfo(list, i, &device)) {
                if (GetLastError() == ERROR_NO_MORE_ITEMS) break;
                throw UsbError("Error enumerando dispositivos USB");
            }
            wchar_t instance[512]{};
            if (!SetupDiGetDeviceInstanceIdW(list, &device, instance, 511, nullptr)) continue;
            std::wstring id = instance;
            for (wchar_t& c : id) c = static_cast<wchar_t>(std::towupper(c));
            // Skip interface children (MI_xx): the parent entry already describes the device.
            if (id.rfind(L"USB\\VID_", 0) != 0 || id.find(L"&MI_") != std::wstring::npos) continue;
            DEVINST parent{};
            wchar_t parentId[512]{};
            if (CM_Get_Parent(&parent, device.DevInst, 0) == CR_SUCCESS &&
                CM_Get_Device_IDW(parent, parentId, 512, 0) == CR_SUCCESS &&
                sameUsbProduct(id, parentId)) continue;
            auto pid = id.find(L"&PID_");
            if (pid == std::wstring::npos) continue;
            unsigned long vendor = std::wcstoul(id.c_str() + 8, nullptr, 16);
            unsigned long product = std::wcstoul(id.c_str() + pid + 5, nullptr, 16);
            char ids[16]{};
            std::snprintf(ids, sizeof(ids), "%04lx\t%04lx\t", vendor & 0xffff, product & 0xffff);
            output += ids + property(list, device, SPDRP_DEVICEDESC) + "\t" + property(list, device, SPDRP_MFG) + "\t" + property(list, device, SPDRP_SERVICE) + "\n";
        }
    } catch (...) { SetupDiDestroyDeviceInfoList(list); throw; }
    SetupDiDestroyDeviceInfoList(list);
    return output;
}
}
