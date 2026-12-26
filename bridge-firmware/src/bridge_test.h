#pragma once

/* Plumbing self-test (test builds only): runs at every boot, joins the test
 * Wi-Fi, POSTs synthetic tokens to the matching fake receiver, logs
 * PASS/FAIL, and hangs. No buttons needed. Fully synthetic: no phone, no
 * account, no real tokens, and never the live Portal (the fake advertises
 * the test ble name the live Portal never uses).
 */
void bridge_plumbing_boot_test(void);
