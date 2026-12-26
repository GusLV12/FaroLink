#include <windows.h>
#include <mfapi.h>
#include <mfidl.h>
#include <mfreadwrite.h>
#include <wrl/client.h>
#include <iostream>
#include <string>
#include "webcam_capture.hpp"
#include "webcams.hpp"

namespace {
constexpr DWORD readMillis = 6000;

// Reads the camera the way that FaroLink reads a webcam. Counts and measures; no image is kept, shown or saved.
HRESULT capture(IMFActivate* device, unsigned int& frames) {
    WCHAR* link = nullptr;
    UINT32 length = 0;
    const HRESULT hr = device->GetAllocatedString(MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE_VIDCAP_SYMBOLIC_LINK, &link, &length);
    if (FAILED(hr)) return hr;
    const std::wstring name(link, length);
    CoTaskMemFree(link);
    try {
        farolink::WebcamCapture camera(name);
        const ULONGLONG end = GetTickCount64() + readMillis;
        while (GetTickCount64() < end) if (!camera.read().empty()) ++frames;
        return S_OK;
    } catch (const std::exception& e) { std::cerr << e.what() << '\n'; return E_FAIL; }
}

// Counts frames only; no image is kept, shown or saved.
HRESULT readFrames(IMFMediaSource* source, unsigned int& frames) {
    Microsoft::WRL::ComPtr<IMFSourceReader> reader;
    HRESULT hr = MFCreateSourceReaderFromMediaSource(source, nullptr, &reader);
    const ULONGLONG end = GetTickCount64() + readMillis;
    while (SUCCEEDED(hr) && GetTickCount64() < end) {
        DWORD flags = 0;
        Microsoft::WRL::ComPtr<IMFSample> sample;
        hr = reader->ReadSample(static_cast<DWORD>(MF_SOURCE_READER_FIRST_VIDEO_STREAM), 0, nullptr, &flags, nullptr, &sample);
        if (SUCCEEDED(hr) && (flags & (MF_SOURCE_READERF_ERROR | MF_SOURCE_READERF_ENDOFSTREAM))) hr = E_FAIL;
        if (SUCCEEDED(hr) && sample) ++frames;
    }
    return hr;
}
}

int main(int argc, char** argv) {
    const std::string mode = argc == 2 ? argv[1] : "";
    if (mode == "--webcams") {
        // Names only: a symbolic link may hold a serial number.
        try {
            const std::string list = farolink::listWebcams();
            for (size_t at = 0; at < list.size(); ) {
                const size_t tab = list.find('\t', at), end = list.find('\n', at);
                std::cout << list.substr(tab + 1, end - tab - 1) << '\n';
                at = end + 1;
            }
            return 0;
        } catch (const std::exception& e) { std::cerr << e.what() << '\n'; return 1; }
    }
    const bool shared = mode == "--read-shared";
    const bool webcam = mode == "--capture";
    const bool read = shared || webcam || mode == "--read";
    const bool openSource = read || mode == "--open";
    if (argc > 2 || (argc == 2 && !openSource)) { std::cerr << "Uso: farolink-camera-diagnostic [--open | --read | --read-shared | --capture | --webcams]\n"; return 1; }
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
    unsigned int frames = 0;
    if (SUCCEEDED(hr)) {
        for (UINT32 i = 0; i < count; ++i) {
            WCHAR* name = nullptr;
            UINT32 length = 0;
            if (SUCCEEDED(devices[i]->GetAllocatedString(MF_DEVSOURCE_ATTRIBUTE_FRIENDLY_NAME, &name, &length)) && name) {
                const std::wstring label(name, length);
                // Windows appends a virtual-camera suffix to the requested friendly name.
                if (label == L"FaroLink" || label.rfind(L"FaroLink ", 0) == 0) {
                    ++found;
                    if (webcam && !opened) { openResult = capture(devices[i], frames); opened = SUCCEEDED(openResult); }
                    else if (openSource && !opened) {
                        Microsoft::WRL::ComPtr<IMFMediaSource> source;
                        Microsoft::WRL::ComPtr<IMFPresentationDescriptor> descriptor;
                        // Without this attribute Windows opens the camera in controlling mode, one application at a time.
                        openResult = shared ? devices[i]->SetUINT32(MF_DEVSOURCE_ATTRIBUTE_FRAMESERVER_SHARE_MODE, 1) : S_OK;
                        if (SUCCEEDED(openResult)) openResult = devices[i]->ActivateObject(IID_PPV_ARGS(&source));
                        if (SUCCEEDED(openResult)) openResult = source->CreatePresentationDescriptor(&descriptor);
                        if (SUCCEEDED(openResult) && read) openResult = readFrames(source.Get(), frames);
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
    if (openSource && !opened) { std::cerr << "No se pudo abrir la fuente de cámara (HRESULT " << std::hex << static_cast<unsigned long>(openResult) << std::dec << "). Fotogramas: " << frames << ".\n"; return 3; }
    if (read) std::cout << "Fotogramas recibidos: " << frames << '\n';
    if (openSource) std::cout << "Fuente de cámara FaroLink abierta correctamente.\n";
    return 0;
}
