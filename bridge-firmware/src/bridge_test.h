#pragma once

/* BOOT-held plumbing self-test (test builds only). Joins the test Wi-Fi and
 * POSTs synthetic tokens to the matching fake receiver. Returns immediately
 * when BOOT is not held; otherwise runs the test, logs PASS/FAIL, and hangs.
 * Fully synthetic: no phone, no account, no real tokens, and never the live
 * Portal (the fake advertises the test ble name the live Portal never uses).
 */
void bridge_plumbing_boot_test(void);
