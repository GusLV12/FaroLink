#include <windows.h>
#include <mfapi.h>
#include <mfidl.h>
#include <wrl/client.h>
#include <iostream>
#include <string>

int main(int argc, char** argv) {
    const bool openSource = argc == 2 && std::string(argv[1]) == "--open";
    if (argc > 2 || (argc == 2 && !openSource)) { std::cerr << "Uso: farolink-camera-diagnostic [--open]\n"; return 1; }
    const HRESULT com = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
    if (FAILED(com)) { std::cerr << "No se pudo iniciar COM.\n"; return 1; }
    const HRESULT started = MFStartup(MF_VERSION);
    if (FAILED(started)) { CoUninitialize(); std::cerr << "No se pudo iniciar Media Foundation.\n"; return 1; }
    Microsoft::WRL::ComPtr<IMFAttributes> attributes;
    IMFActivate** devices = nullptr;
    UINT32 count = 0;
    HRESULT hr = MFCreateAttributes(&attributes, 1);
    if (SUCCEEDED(hr)) hr = attributes->SetGUID(MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE, MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE_VIDCAP_GUID);
    if (SUCCEEDED(hr)) hr = MFEnumDeviceSources(attributes.Get(), &devices, &count);
    unsigned int found = 0;
    bool opened = false;
    HRESULT openResult = E_FAIL;
    if (SUCCEEDED(hr)) {
        for (UINT32 i = 0; i < count; ++i) {
            WCHAR* name = nullptr;
            UINT32 length = 0;
            if (SUCCEEDED(devices[i]->GetAllocatedString(MF_DEVSOURCE_ATTRIBUTE_FRIENDLY_NAME, &name, &length)) && name) {
                const std::wstring label(name, length);
                // Windows appends a virtual-camera suffix to the requested friendly name.
                if (label == L"FaroLink" || label.rfind(L"FaroLink ", 0) == 0) {
                    ++found;
                    if (openSource && !opened) {
                        Microsoft::WRL::ComPtr<IMFMediaSource> source;
                        Microsoft::WRL::ComPtr<IMFPresentationDescriptor> descriptor;
                        openResult = devices[i]->ActivateObject(IID_PPV_ARGS(&source));
                        if (SUCCEEDED(openResult)) openResult = source->CreatePresentationDescriptor(&descriptor);
                        opened = SUCCEEDED(openResult);
                        if (source) source->Shutdown();
                    }
                }
            }
            CoTaskMemFree(name);
            devices[i]->Release();
        }
    }
    CoTaskMemFree(devices);
    attributes.Reset();
    MFShutdown();
    CoUninitialize();
    if (FAILED(hr)) { std::cerr << "No se pudieron enumerar las cámaras (HRESULT " << std::hex << static_cast<unsigned long>(hr) << ").\n"; return 1; }
    std::cout << "Cámaras FaroLink enumeradas: " << found << '\n';
    if (!found) return 2;
    if (openSource && !opened) { std::cerr << "No se pudo abrir la fuente de cámara (HRESULT " << std::hex << static_cast<unsigned long>(openResult) << ").\n"; return 3; }
    if (openSource) std::cout << "Fuente de cámara FaroLink abierta correctamente.\n";
    return 0;
}
