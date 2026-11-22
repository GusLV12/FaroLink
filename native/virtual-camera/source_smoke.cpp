#include <windows.h>
#include <mfapi.h>
#include <mfidl.h>
#include <wrl/client.h>

using Microsoft::WRL::ComPtr;
int wmain(int argc, wchar_t** argv) {
    if (argc != 2 || FAILED(CoInitializeEx(nullptr, COINIT_MULTITHREADED))) return 1;
    if (FAILED(MFStartup(MF_VERSION))) { CoUninitialize(); return 2; }
    HMODULE module = LoadLibraryW(argv[1]);
    int result = 3;
    if (module) {
        using Factory = HRESULT (STDAPICALLTYPE*)(REFCLSID, REFIID, void**);
        auto get = reinterpret_cast<Factory>(GetProcAddress(module, "DllGetClassObject"));
        const CLSID clsid{0xad92d0a1, 0x8ed8, 0x4eba, {0x9d, 0x79, 0x44, 0x2a, 0x65, 0x68, 0x43, 0xf1}};
        {
            ComPtr<IClassFactory> factory;
            ComPtr<IMFActivate> activate;
            ComPtr<IMFMediaSource> source;
            ComPtr<IMFPresentationDescriptor> descriptor;
            if (get && SUCCEEDED(get(clsid, IID_PPV_ARGS(&factory))) &&
                SUCCEEDED(factory->CreateInstance(nullptr, IID_PPV_ARGS(&activate))) &&
                SUCCEEDED(activate->ActivateObject(IID_PPV_ARGS(&source))) &&
                SUCCEEDED(source->CreatePresentationDescriptor(&descriptor))) {
                DWORD streams{};
                ComPtr<IMFStreamDescriptor> stream;
                ComPtr<IMFMediaTypeHandler> handler;
                BOOL selected = FALSE;
                DWORD count = 0;
                if (SUCCEEDED(descriptor->GetStreamDescriptorCount(&streams)) && streams == 1 &&
                    SUCCEEDED(descriptor->GetStreamDescriptorByIndex(0, &selected, &stream)) &&
                    SUCCEEDED(stream->GetMediaTypeHandler(&handler)) &&
                    SUCCEEDED(handler->GetMediaTypeCount(&count)) && count == 18) {
                    bool profiles[3][3]{}; bool valid = true;
                    for (DWORD i = 0; i < count; ++i) {
                        ComPtr<IMFMediaType> type; UINT32 w = 0, h = 0, fps = 0, denominator = 0;
                        if (FAILED(handler->GetMediaTypeByIndex(i, &type)) ||
                            FAILED(MFGetAttributeSize(type.Get(), MF_MT_FRAME_SIZE, &w, &h)) ||
                            FAILED(MFGetAttributeRatio(type.Get(), MF_MT_FRAME_RATE, &fps, &denominator)) || denominator != 1) { valid = false; break; }
                        const int si = w == 640 && h == 480 ? 0 : w == 1280 && h == 720 ? 1 : w == 1920 && h == 1080 ? 2 : -1;
                        const int fi = fps == 15 ? 0 : fps == 30 ? 1 : fps == 60 ? 2 : -1;
                        if (si < 0 || fi < 0) { valid = false; break; }
                        profiles[si][fi] = true;
                    }
                    for (const auto& row : profiles) for (bool present : row) valid = valid && present;
                    if (valid) result = 0;
                }
            }
            if (source) source->Shutdown();
        }
        FreeLibrary(module);
    }
    MFShutdown(); CoUninitialize(); return result;
}
