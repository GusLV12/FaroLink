#include "frame_pipe.h"
#include <sddl.h>
#include <chrono>
#include <cstring>
#include <stdexcept>
#include <algorithm>

namespace farolink::virtual_camera {
namespace {
constexpr uint32_t magic = 0x464c4332;
struct Header { uint32_t marker, length, width, height; };

bool transfer(HANDLE handle, bool writing, void* data, DWORD length, std::atomic<bool>& stopping) {
    auto event = CreateEventW(nullptr, TRUE, FALSE, nullptr);
    if (!event) return false;
    auto* bytes = static_cast<uint8_t*>(data);
    DWORD offset = 0;
    while (offset < length && !stopping.load()) {
        OVERLAPPED op{}; op.hEvent = event;
        ResetEvent(event);
        DWORD count = 0;
        const BOOL done = writing ? WriteFile(handle, bytes + offset, length - offset, &count, &op)
                                  : ReadFile(handle, bytes + offset, length - offset, &count, &op);
        if (!done) {
            if (GetLastError() != ERROR_IO_PENDING) { CloseHandle(event); return false; }
            while (!stopping.load() && WaitForSingleObject(event, 100) == WAIT_TIMEOUT) { }
            if (stopping.load()) {
                CancelIoEx(handle, &op); WaitForSingleObject(event, INFINITE);
                CloseHandle(event); return false;
            }
            if (!GetOverlappedResult(handle, &op, &count, FALSE)) { CloseHandle(event); return false; }
        }
        if (count == 0) { CloseHandle(event); return false; }
        offset += count;
    }
    CloseHandle(event);
    return offset == length;
}
}

FramePublisher::FramePublisher(bool testCurrentUser, const wchar_t* name) : name_(name) {
    PSECURITY_DESCRIPTOR descriptor{};
    // Camera FrameServer runs as LocalService. Never give arbitrary local users
    // direct access to video, bypassing Windows camera privacy permissions.
    const wchar_t* acl = testCurrentUser ? L"D:P(A;;GA;;;SY)(A;;GA;;;LS)(A;;GA;;;OW)"
                                       : L"D:P(A;;GA;;;SY)(A;;GRGW;;;LS)";
    if (!ConvertStringSecurityDescriptorToSecurityDescriptorW(acl, SDDL_REVISION_1, &descriptor, nullptr)) throw std::runtime_error("No se pudo crear la seguridad de la cámara virtual");
    SECURITY_ATTRIBUTES attributes{sizeof(attributes), descriptor, FALSE};
    pipe_ = CreateNamedPipeW(name_.c_str(), PIPE_ACCESS_DUPLEX | FILE_FLAG_OVERLAPPED | FILE_FLAG_FIRST_PIPE_INSTANCE,
        PIPE_TYPE_BYTE | PIPE_READMODE_BYTE | PIPE_WAIT | PIPE_REJECT_REMOTE_CLIENTS, 1, 65536, 65536, 0, &attributes);
    LocalFree(descriptor);
    if (pipe_ == INVALID_HANDLE_VALUE) throw std::runtime_error("No se pudo iniciar el canal local de cámara virtual");
    try { worker_ = std::thread(&FramePublisher::serve, this); }
    catch (...) { CloseHandle(pipe_); throw; }
}
FramePublisher::~FramePublisher() {
    stopping_ = true;
    CancelIoEx(pipe_, nullptr);
    if (worker_.joinable()) worker_.join();
    CloseHandle(pipe_);
    std::lock_guard lock(mutex_);
    std::fill(latest_.begin(), latest_.end(), 0);
}
void FramePublisher::publish(const uint8_t* rgba, size_t size, uint32_t w, uint32_t h) {
    if (!rgba || !valid_size(w, h) || size != static_cast<size_t>(w) * h * 4 || stopping_) return;
    std::lock_guard lock(mutex_);
    latest_.assign(rgba, rgba + size);
    width_ = w; height_ = h;
    updated_ = GetTickCount64();
}
void FramePublisher::clear() {
    {
        std::lock_guard lock(mutex_);
        std::fill(latest_.begin(), latest_.end(), 0); latest_.clear(); width_ = height_ = 0; updated_ = 0;
    }
    // Discard queued bytes so a consumer cannot receive the last image after stop.
    if (connected_.exchange(false)) { CancelIoEx(pipe_, nullptr); DisconnectNamedPipe(pipe_); }
}
void FramePublisher::serve() {
    HANDLE event = CreateEventW(nullptr, TRUE, FALSE, nullptr);
    if (!event) return;
    std::vector<uint8_t> frame;
    while (!stopping_) {
        OVERLAPPED connect{}; connect.hEvent = event; ResetEvent(event);
        BOOL ok = ConnectNamedPipe(pipe_, &connect);
        DWORD error = ok ? ERROR_SUCCESS : GetLastError();
        if (error == ERROR_IO_PENDING) {
            while (!stopping_ && WaitForSingleObject(event, 100) == WAIT_TIMEOUT) { }
            if (stopping_) { CancelIoEx(pipe_, &connect); WaitForSingleObject(event, INFINITE); break; }
            DWORD ignored{}; if (!GetOverlappedResult(pipe_, &connect, &ignored, FALSE)) { DisconnectNamedPipe(pipe_); continue; }
        } else if (error != ERROR_SUCCESS && error != ERROR_PIPE_CONNECTED) { Sleep(100); continue; }
        connected_ = true;
        while (!stopping_) {
            uint8_t request{};
            if (!transfer(pipe_, false, &request, 1, stopping_) || request != 1) break;
            bool fresh = false; uint32_t w = 0, h = 0;
            {
                std::lock_guard lock(mutex_);
                fresh = !latest_.empty() && valid_size(width_, height_) && GetTickCount64() - updated_ < 1000;
                if (fresh) { frame = latest_; w = width_; h = height_; }
            }
            Header header{magic, fresh ? static_cast<uint32_t>(frame.size()) : 0, w, h};
            if (!transfer(pipe_, true, &header, sizeof(header), stopping_)) break;
            if (fresh && !transfer(pipe_, true, frame.data(), static_cast<DWORD>(frame.size()), stopping_)) break;
        }
        connected_ = false;
        DisconnectNamedPipe(pipe_);
        std::fill(frame.begin(), frame.end(), 0);
        frame.clear();
    }
    std::fill(frame.begin(), frame.end(), 0);
    CloseHandle(event);
}

FrameConsumer::FrameConsumer(const wchar_t* name) : name_(name), worker_(&FrameConsumer::receive, this) {}
FrameConsumer::~FrameConsumer() {
    stopping_ = true;
    if (worker_.joinable()) worker_.join();
    std::lock_guard lock(mutex_);
    std::fill(latest_.begin(), latest_.end(), 0);
}
bool FrameConsumer::copy(uint8_t* rgba, size_t size) {
    if (!rgba || size != frame_bytes) return false;
    std::lock_guard lock(mutex_);
    if (latest_.size() != frame_bytes || GetTickCount64() - updated_ >= 1000) return false;
    std::memcpy(rgba, latest_.data(), frame_bytes);
    return true;
}
bool FrameConsumer::copy_frame(std::vector<uint8_t>& rgba, uint32_t& w, uint32_t& h) {
    std::lock_guard lock(mutex_);
    if (latest_.empty() || !valid_size(width_, height_) || GetTickCount64() - updated_ >= 1000) return false;
    rgba = latest_; w = width_; h = height_; return true;
}
void FrameConsumer::receive() {
    std::vector<uint8_t> frame;
    while (!stopping_) {
        HANDLE pipe = CreateFileW(name_.c_str(), GENERIC_READ | GENERIC_WRITE, 0, nullptr, OPEN_EXISTING, FILE_FLAG_OVERLAPPED, nullptr);
        if (pipe == INVALID_HANDLE_VALUE) { Sleep(100); continue; }
        while (!stopping_) {
            uint8_t request = 1; Header header{};
            if (!transfer(pipe, true, &request, 1, stopping_) || !transfer(pipe, false, &header, sizeof(header), stopping_)) break;
            if (header.marker != magic || (header.length && (!valid_size(header.width, header.height) || header.length != header.width * header.height * 4 || header.length > max_frame_bytes))) break;
            if (header.length) { frame.resize(header.length); if (!transfer(pipe, false, frame.data(), header.length, stopping_)) break; }
            {
                std::lock_guard lock(mutex_);
                if (header.length) { latest_ = frame; width_ = header.width; height_ = header.height; updated_ = GetTickCount64(); }
                else { std::fill(latest_.begin(), latest_.end(), 0); latest_.clear(); width_ = height_ = 0; updated_ = 0; }
            }
            Sleep(15);
        }
        CloseHandle(pipe);
        std::lock_guard lock(mutex_);
        std::fill(latest_.begin(), latest_.end(), 0); latest_.clear(); width_ = height_ = 0; updated_ = 0;
    }
    std::fill(frame.begin(), frame.end(), 0);
}
}
