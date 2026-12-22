#include <windows.h>
#include <mfapi.h>
#include <mfidl.h>
#include <wrl/client.h>
#include <stdexcept>
#include "webcams.hpp"

namespace farolink {
namespace {
std::wstring attribute(IMFActivate* device, const GUID& key) {
    WCHAR* value = nullptr;
    UINT32 length = 0;
    std::wstring result;
    if (SUCCEEDED(device->GetAllocatedString(key, &value, &length)) && value) result.assign(value, length);
    CoTaskMemFree(value);
    return result;
}
std::string utf8(const std::wstring& text) {
    const int size = WideCharToMultiByte(CP_UTF8, 0, text.data(), static_cast<int>(text.size()), nullptr, 0, nullptr, nullptr);
    std::string result(size > 0 ? static_cast<size_t>(size) : 0, '\0');
    if (size > 0) WideCharToMultiByte(CP_UTF8, 0, text.data(), static_cast<int>(text.size()), result.data(), size, nullptr, nullptr);
    for (char& c : result) if (static_cast<unsigned char>(c) < 0x20) c = ' ';
    return result;
}
}
std::string listWebcams() {
    // The caller's thread may already use COM in another mode; that is fine for enumeration.
    const HRESULT com = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
    HRESULT hr = MFStartup(MF_VERSION, MFSTARTUP_LITE);
    const bool started = SUCCEEDED(hr);
    std::string output;
    {
        Microsoft::WRL::ComPtr<IMFAttributes> attributes;
        IMFActivate** devices = nullptr;
        UINT32 count = 0;
        if (SUCCEEDED(hr)) hr = MFCreateAttributes(&attributes, 1);
        if (SUCCEEDED(hr)) hr = attributes->SetGUID(MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE, MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE_VIDCAP_GUID);
        if (SUCCEEDED(hr)) hr = MFEnumDeviceSources(attributes.Get(), &devices, &count);
        if (SUCCEEDED(hr)) for (UINT32 i = 0; i < count; ++i) {
            const auto link = attribute(devices[i], MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE_VIDCAP_SYMBOLIC_LINK);
            if (usbCameraLink(link)) output += utf8(link) + "\t" + utf8(attribute(devices[i], MF_DEVSOURCE_ATTRIBUTE_FRIENDLY_NAME)) + "\n";
            devices[i]->Release();
        }
        CoTaskMemFree(devices);
    }
    if (started) MFShutdown();
    if (SUCCEEDED(com)) CoUninitialize();
    if (FAILED(hr)) throw std::runtime_error("Windows no pudo enumerar las cámaras");
    return output;
}
}
