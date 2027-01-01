// Helpers for run_javascript. Each function makes solus.call requests, so keep the calls deterministic.
// Usage: const serial = solus.require("arduino-serial/lib/serial.js");
//        return await serial.query({ data: "STATUS\n", baud: 115200 });
module.exports = {
  // Opens the port, writes `data`, reads the reply and closes the port. Returns the read result.
  async query(options) {
    const opts = options || {};
    const open = await solus.call("usb_serial_open", opts.device ? { device: opts.device, baud: opts.baud || 115200 } : { baud: opts.baud || 115200 });
    if (!open || open.status !== "ok") return { status: "error", step: "open", detail: open };
    await solus.call("usb_serial_write", { data: String(opts.data || "") });
    const reply = await solus.call("usb_serial_read", { timeout_ms: opts.timeout_ms || 1500 });
    await solus.call("usb_serial_close", {});
    return reply;
  }
};
