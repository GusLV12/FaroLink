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
                if (SUCCEEDED(descriptor->GetStreamDescriptorCount(&streams)) && streams == 1) result = 0;
            }
            if (source) source->Shutdown();
        }
        FreeLibrary(module);
    }
    MFShutdown(); CoUninitialize(); return result;
}
