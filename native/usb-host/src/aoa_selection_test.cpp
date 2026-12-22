#include "aoa_selection.hpp"
#include <iostream>

int main() {
    using namespace farolink::selection;
    auto check = [](bool ok, const char* name) { if (!ok) { std::cerr << name << '\n'; std::exit(1); } };
    const wchar_t valid[] = L"OTHER\0USB\\Vid_18D1&Pid_2D01&MI_00\0";
    std::vector<std::wstring> ids;
    check(parseMulti(valid, std::size(valid), ids), "valid multi string");
    check(accessory(ids, L"WinUsb"), "AOA WinUSB accepted");
    check(!accessory(ids, L"usbccgp"), "wrong service rejected");
    check(!accessory({L"USB\\VID_18D1&PID_2D01&MI_01"}, L"WinUSB"), "ADB rejected");
    check(!accessory({L"USB\\VID_18D1&PID_2D01&MI_00_EXTRA"}, L"WinUSB"), "partial hardware ID rejected");
    check(accessory({L"USB\\VID_18D1&PID_2D00&REV_0419", L"USB\\VID_18D1&PID_2D00"}, L"WinUSB"), "AOA without debugging accepted");
    check(!accessory({L"USB\\VID_18D1&PID_2D00&REV_0419"}, L"WinUSB"), "revision alone rejected");
    check(!accessory({L"USB\\VID_18D1&PID_2D01"}, L"WinUSB"), "composite device rejected");
    check(!accessoryHardware({L"USB\\VID_22B8&PID_2D00"}), "other vendor rejected");
    check(accessoryHardware({L"USB\\VID_18D1&PID_2D01&MI_00"}), "function identified without a driver");
    const wchar_t malformed[] = {L'x', 0};
    check(!parseMulti(malformed, std::size(malformed), ids), "unterminated multi string rejected");
    constexpr GUID own{0x79d82357, 0xd1a6, 0x4cc3, {0x9f, 0x32, 0x2d, 0x8a, 0xd1, 0x5e, 0x50, 0x07}};
    std::vector<GUID> guids{own};
    addGuids(guids, {L"{79D82357-D1A6-4CC3-9F32-2D8AD15E5007}", L"{C9D6C4FD-C0EE-4ED9-BBFE-7F94002C3CB1}", L"garbage"});
    check(guids.size() == 2 && IsEqualGUID(guids.front(), own), "own and third party GUIDs deduplicated");
    check(sameInstance(L"", L"USB\\A") && sameInstance(L"usb\\a", L"USB\\A"), "same device accepted");
    check(!sameInstance(L"USB\\A", L"USB\\B"), "multiple devices rejected");
    std::vector<std::wstring> attempts;
    check(tryPaths({L"own", L"third-party"}, [&](const auto& path) { attempts.push_back(path); return path == L"third-party"; }), "fallback to second interface");
    check(attempts == std::vector<std::wstring>{L"own", L"third-party"}, "fallback attempt order");
    check(!tryPaths({L"own", L"third-party"}, [](const auto&) { return false; }), "all interface attempts failed");
    return 0;
}
