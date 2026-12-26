#include <windows.h>
#include <shobjidl.h>
#include <shlobj.h>
#include <wrl/client.h>
#include <jni.h>

using Microsoft::WRL::ComPtr;

namespace {
struct Apartment {
    HRESULT result = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED | COINIT_DISABLE_OLE1DDE);
    ~Apartment() { if (SUCCEEDED(result)) CoUninitialize(); }
};
struct Failure { HRESULT code; };
void check(HRESULT code) { if (FAILED(code)) throw Failure{code}; }

/** The window that was clicked, so the dialog opens over it and blocks it. Never one of another program. */
HWND ownWindow() {
    HWND window = GetForegroundWindow(); DWORD process = 0;
    GetWindowThreadProcessId(window, &process);
    return process == GetCurrentProcessId() ? window : nullptr;
}
}

/** Shows the file explorer of this Windows version. Returns null if nothing was chosen. Needs a thread of its own. */
extern "C" JNIEXPORT jstring JNICALL Java_com_farolink_desktop_usb_NativePictureDialog_open(JNIEnv* env, jobject) {
    try {
        Apartment apartment; check(apartment.result);
        ComPtr<IFileOpenDialog> dialog;
        check(CoCreateInstance(CLSID_FileOpenDialog, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&dialog)));
        // Remembers its own last folder, apart from any other dialog of the application.
        const GUID memory{0x6d1c0c52, 0x5a0e, 0x4b57, {0x9b, 0x3e, 0x41, 0x0f, 0x7a, 0x9c, 0x2d, 0x18}};
        check(dialog->SetClientGuid(memory));
        const COMDLG_FILTERSPEC types[]{{L"Im\u00e1genes (JPG, PNG, BMP)", L"*.jpg;*.jpeg;*.png;*.bmp"}};
        check(dialog->SetFileTypes(1, types));
        check(dialog->SetTitle(L"Elegir imagen de fondo"));
        FILEOPENDIALOGOPTIONS options = 0;
        check(dialog->GetOptions(&options));
        check(dialog->SetOptions(options | FOS_FORCEFILESYSTEM | FOS_FILEMUSTEXIST | FOS_NOCHANGEDIR));
        ComPtr<IShellItem> pictures;
        if (SUCCEEDED(SHGetKnownFolderItem(FOLDERID_Pictures, KF_FLAG_DEFAULT, nullptr, IID_PPV_ARGS(&pictures)))) dialog->SetDefaultFolder(pictures.Get());
        const HRESULT shown = dialog->Show(ownWindow());
        if (shown == HRESULT_FROM_WIN32(ERROR_CANCELLED)) return nullptr;
        check(shown);
        ComPtr<IShellItem> chosen; check(dialog->GetResult(&chosen));
        PWSTR path = nullptr; check(chosen->GetDisplayName(SIGDN_FILESYSPATH, &path));
        jstring result = env->NewString(reinterpret_cast<const jchar*>(path), static_cast<jsize>(wcslen(path)));
        CoTaskMemFree(path);
        return result;
    } catch (const Failure& failure) {
        char text[64]; wsprintfA(text, "Selector de archivos: 0x%08lX", failure.code);
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), text);
        return nullptr;
    }
}
