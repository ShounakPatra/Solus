// Helpers for run_javascript. Usage: const ble = solus.require("ble-sensors/lib/ble.js");
module.exports = {
  // Reads the standard battery level characteristic (180F / 2A19) of one device.
  async battery(options) {
    const address = options && options.address;
    if (!address) return { status: "error", detail: "address is required" };
    return await solus.call("ble_read", { address: address, service: "180F", characteristic: "2A19" });
  },
  // Scans for nearby devices for `seconds` (default 5).
  async scan(options) {
    return await solus.call("ble_scan", { seconds: (options && options.seconds) || 5 });
  }
};
