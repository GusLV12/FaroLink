#include "aoa.hpp"
#include <iostream>
int main(int argc, char** argv) {
    try {
        if (argc == 2 && std::string(argv[1]) == "--list") { std::cout << farolink::listUsbDevices(); return 0; }
        if (argc == 2 && std::string(argv[1]) == "--accessory") { std::cout << farolink::accessoryStatus(); return 0; }
        if (argc == 2 && std::string(argv[1]) == "--accessory-known") { std::cout << farolink::accessoryStatus(true); return 0; }
        if (argc == 2 && std::string(argv[1]) == "--open") {
            farolink::Accessory accessory;
            std::cout << "AOA bulk interface available\n"; return 0;
        }
        if (argc < 4 || (std::string(argv[1]) != "--probe" && std::string(argv[1]) != "--switch")) {
            std::cerr << "Usage: farolink-usb-diagnostic --probe|--switch VID PID (hex), --open, --list, --accessory or --accessory-known\n"; return 2;
        }
        int version = farolink::negotiate(static_cast<uint16_t>(std::stoul(argv[2], nullptr, 16)), static_cast<uint16_t>(std::stoul(argv[3], nullptr, 16)), std::string(argv[1]) == "--switch");
        std::cout << "AOA protocol=" << version << '\n'; return 0;
    } catch (const std::exception& e) { std::cerr << e.what() << '\n'; return 1; }
}
