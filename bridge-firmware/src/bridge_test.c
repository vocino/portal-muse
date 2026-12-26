/* See bridge_test.h. */

#include "bridge_test.h"

#include "driver/gpio.h"
#include "esp_log.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"

#include "bridge_mdns.h"
#include "bridge_post.h"
#include "wifi_mgr.h"

static const char *TAG = "bridge.test";

void bridge_plumbing_boot_test(void) {
#if !CONFIG_HOMEHUB_BRIDGE_PLUMBING_TEST
    return;
#else
    gpio_config_t cfg = {
        .pin_bit_mask = 1ULL << CONFIG_HOMEHUB_BUTTON_GPIO,
        .mode = GPIO_MODE_INPUT,
        .pull_up_en = GPIO_PULLUP_ENABLE,
        .pull_down_en = GPIO_PULLDOWN_DISABLE,
        .intr_type = GPIO_INTR_DISABLE,
    };
    gpio_config(&cfg);
    vTaskDelay(pdMS_TO_TICKS(100));
    if (gpio_get_level(CONFIG_HOMEHUB_BUTTON_GPIO) != 0) return;  /* not held */
    ESP_LOGI(TAG, "BOOT held: synthetic plumbing test");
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
