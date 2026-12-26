/* See bridge_test.h. */

#include "bridge_test.h"

#include "esp_log.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"

#include "bridge_mdns.h"
#include "bridge_post.h"
#include "identity.h"
#include "wifi_mgr.h"

static const char *TAG = "bridge.test";

void bridge_plumbing_boot_test(void) {
#if !CONFIG_HOMEHUB_BRIDGE_PLUMBING_TEST
    return;
#else
    /* Test builds always run the plumbing check at boot: no buttons needed. */
    ESP_LOGI(TAG, "synthetic plumbing test");
    /* The test runs before app_run(), so identity is not up yet. The mDNS
     * ble-match and the POST body both need it: without this every Portal
     * is rejected as "not mine" and resolve always fails. */
    identity_init();
    wifi_mgr_init();
    bool pass = false;
    if (!CONFIG_HOMEHUB_TEST_WIFI_SSID[0]) {
        ESP_LOGE(TAG, "no test wifi ssid configured");
    } else if (!wifi_mgr_connect(CONFIG_HOMEHUB_TEST_WIFI_SSID,
                                 CONFIG_HOMEHUB_TEST_WIFI_PASS, 15000)) {
        ESP_LOGE(TAG, "test wifi join failed");
    } else {
        pass = bridge_deliver_to_portal("SYNTHETIC_ACCESS", "SYNTHETIC_REFRESH",
                                        "synthetic-user", "", "", "");
    }
    ESP_LOGI(TAG, "PLUMBING TEST %s", pass ? "PASS" : "FAIL");
    for (;;) vTaskDelay(pdMS_TO_TICKS(1000));
#endif
}
