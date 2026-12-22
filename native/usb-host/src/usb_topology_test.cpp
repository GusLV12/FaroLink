#include "usb_topology.hpp"
#include "webcams.hpp"
#include <cstdlib>

int main() {
    using farolink::sameUsbProduct;
    const wchar_t* phone = L"USB\\VID_18D1&PID_2D01\\phone-1";
    if (!sameUsbProduct(L"USB\\VID_18D1&PID_2D01&ADB\\child", phone)) return EXIT_FAILURE;
    if (!sameUsbProduct(L"usb\\vid_18d1&pid_2d01&MS_COMP_MTP\\child", phone)) return EXIT_FAILURE;
    if (sameUsbProduct(L"USB\\VID_18D1&PID_2D01\\phone-2", L"USB\\VID_1234&PID_5678\\hub")) return EXIT_FAILURE;
    if (sameUsbProduct(L"USB\\VID_18D1&PID_2D01\\phone-1", L"USB\\ROOT_HUB30\\hub")) return EXIT_FAILURE;
    if (sameUsbProduct(L"USB\\VID_18D1&PID_2D010\\bad", phone)) return EXIT_FAILURE;
    if (sameUsbProduct(L"USB\\VID_ZZZZ&PID_2D01\\bad", phone)) return EXIT_FAILURE;
    using farolink::usbCameraLink;
    if (!usbCameraLink(L"\\\\?\\usb#vid_1234&pid_5678&mi_00#x") || !usbCameraLink(L"\\\\?\\USB#VID_1234&PID_5678#x")) return EXIT_FAILURE;
    if (usbCameraLink(L"\\\\?\\swd#vcamdevapi#x") || usbCameraLink(L"") || usbCameraLink(L"usb#x")) return EXIT_FAILURE;
    return EXIT_SUCCESS;
}
