#include <windows.h>
#include <initguid.h>
#include <devpkey.h>
#include "aoa.hpp"
#include "aoa_selection.hpp"
#include <setupapi.h>
#include <cfgmgr32.h>

namespace farolink {
namespace {
std::string clean(const wchar_t* text) {
    int size = WideCharToMultiByte(CP_UTF8, 0, text, -1, nullptr, 0, nullptr, nullptr);
    if (size <= 1) return {};
    std::string result(static_cast<size_t>(size), '\0');
    WideCharToMultiByte(CP_UTF8, 0, text, -1, result.data(), size, nullptr, nullptr);
    result.pop_back();
    for (char& c : result) if (static_cast<unsigned char>(c) < 0x20) c = ' ';
    return result;
}
std::string text(HDEVINFO list, SP_DEVINFO_DATA& device, const DEVPROPKEY& key) {
    wchar_t buffer[512]{};
    DEVPROPTYPE type{};
    if (!SetupDiGetDevicePropertyW(list, &device, &key, &type, reinterpret_cast<PBYTE>(buffer), sizeof(buffer) - sizeof(wchar_t), nullptr, 0) || type != DEVPROP_TYPE_STRING) return {};
    return clean(buffer);
}
size_t identifiers(HDEVINFO list, SP_DEVINFO_DATA& device) {
    HKEY key = SetupDiOpenDevRegKey(list, &device, DICS_FLAG_GLOBAL, 0, DIREG_DEV, KEY_READ);
    if (key == INVALID_HANDLE_VALUE) return 0;
    wchar_t values[4096]{};
    DWORD bytes = sizeof(values), type = 0;
    const LONG result = RegQueryValueExW(key, L"DeviceInterfaceGUIDs", nullptr, &type, reinterpret_cast<BYTE*>(values), &bytes);
    RegCloseKey(key);
    std::vector<std::wstring> parsed;
    if (result != ERROR_SUCCESS || type != REG_MULTI_SZ || bytes % sizeof(wchar_t) || !selection::parseMulti(values, bytes / sizeof(wchar_t), parsed)) return 0;
    std::vector<GUID> guids;
    selection::addGuids(guids, parsed);
    return guids.size();
}
}
// Reads Windows setup data only: it opens no device and never exposes the instance ID, which may hold a serial number.
std::string accessoryStatus(bool includeDisconnected) {
    HDEVINFO list = SetupDiGetClassDevsW(nullptr, L"USB", nullptr, DIGCF_ALLCLASSES | (includeDisconnected ? 0 : DIGCF_PRESENT));
    if (list == INVALID_HANDLE_VALUE) throw UsbError("No se pudo leer el controlador del accesorio");
    std::string output;
    try {
        for (DWORD i = 0; ; ++i) {
            SP_DEVINFO_DATA device{}; device.cbSize = sizeof(device);
            if (!SetupDiEnumDeviceInfo(list, i, &device)) {
                if (GetLastError() == ERROR_NO_MORE_ITEMS) break;
                throw UsbError("Error leyendo el controlador del accesorio");
            }
            wchar_t ids[4096]{}; DWORD type{}, bytes{};
            std::vector<std::wstring> hardware;
            if (!SetupDiGetDeviceRegistryPropertyW(list, &device, SPDRP_HARDWAREID, &type, reinterpret_cast<PBYTE>(ids), sizeof(ids), &bytes) || type != REG_MULTI_SZ || bytes % sizeof(wchar_t)) continue;
            if (!selection::parseMulti(ids, bytes / sizeof(wchar_t), hardware) || !selection::accessoryHardware(hardware)) continue;
            ULONG status{}, problem{};
            if (CM_Get_DevNode_Status(&status, &problem, device.DevInst, 0) != CR_SUCCESS) { status = 0; problem = CM_PROB_PHANTOM; }
            const bool restart = (status & DN_NEED_RESTART) || problem == CM_PROB_NEED_RESTART;
            output += text(list, device, DEVPKEY_Device_Service) + "\t" + std::to_string(problem) + "\t" + (restart ? "1" : "0") + "\t"
                + text(list, device, DEVPKEY_Device_DriverInfPath) + "\t" + text(list, device, DEVPKEY_Device_DriverProvider) + "\t"
                + std::to_string(identifiers(list, device)) + "\n";
        }
    } catch (...) { SetupDiDestroyDeviceInfoList(list); throw; }
    SetupDiDestroyDeviceInfoList(list);
    return output;
}
}
