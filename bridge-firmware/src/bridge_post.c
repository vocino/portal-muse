/* See bridge_post.h. */

#include "bridge_post.h"

#include <string.h>

#include "cJSON.h"
#include "esp_http_client.h"
#include "esp_log.h"
#include "mbedtls/platform_util.h"

#include "bridge_mdns.h"
#include "identity.h"

static const char *TAG = "bridge.post";

#define MDNS_TIMEOUT_MS 8000
#define HTTP_TIMEOUT_MS 8000

bool bridge_tokens_valid(const char *access_token, const char *refresh_token) {
    return access_token && *access_token && refresh_token && *refresh_token;
}

/* provision_v2 device-token flow always carries token_type "device" (the
 * receivers require exactly that), and stock ble_server does not forward the
 * field, so the bridge states it rather than threading a new arg through. */
/* Receiver schema (from the installed app): code is top-level, tokens live
 * under "pair", and the node key is "node_id". Flat bodies get 400. */
static cJSON *build_body(const bridge_portal_t *portal,
                         const char *access_token,
                         const char *refresh_token,
                         const char *username,
                         const char *api_url,
                         const char *api_url_v2,
                         const char *noise_host) {
    (void)username;  /* not in the receiver schema */
    cJSON *root = cJSON_CreateObject();
    cJSON *pair = cJSON_CreateObject();
    if (!root || !pair) {
        cJSON_Delete(root);
        cJSON_Delete(pair);
        return NULL;
    }
    cJSON_AddStringToObject(root, "code", portal->code);
    cJSON_AddItemToObject(root, "pair", pair);
    cJSON_AddStringToObject(pair, "token_type", "device");
    cJSON_AddStringToObject(pair, "access_token", access_token);
    cJSON_AddStringToObject(pair, "refresh_token", refresh_token);
    cJSON_AddStringToObject(pair, "node_id", identity_node_id());
    if (api_url && *api_url)
        cJSON_AddStringToObject(pair, "api_url", api_url);
    if (api_url_v2 && *api_url_v2)
        cJSON_AddStringToObject(pair, "api_url_v2", api_url_v2);
    if (noise_host && *noise_host)
        cJSON_AddStringToObject(pair, "noise_host", noise_host);
    return root;
}

bool bridge_deliver_to_portal(const char *access_token,
                              const char *refresh_token,
                              const char *username,
                              const char *api_url,
                              const char *api_url_v2,
                              const char *noise_host) {
    if (!bridge_tokens_valid(access_token, refresh_token)) return false;
    bool ok = false;

    bridge_portal_t portal;
    if (!bridge_mdns_resolve_portal(&portal, MDNS_TIMEOUT_MS)) {
        ESP_LOGW(TAG, "portal not found on LAN");
        return false;
    }
    /* The Portal names the bridge it is waiting for; refuse to deliver into
     * a pairing meant for a different board. Missing TXT = old advert. */
    if (portal.ble[0] && strcmp(portal.ble, identity_ble_name()) != 0) {
        ESP_LOGW(TAG, "portal expects a different bridge; not delivering");
        mbedtls_platform_zeroize(&portal, sizeof(portal));
        return false;
    }

    char url[64];
    snprintf(url, sizeof(url), "http://%s:%u/provision", portal.ip, portal.port);

    cJSON *body = build_body(&portal, access_token, refresh_token, username,
                             api_url, api_url_v2, noise_host);
    /* The code has served its purpose in the body; drop it from RAM early. */
    mbedtls_platform_zeroize(portal.code, sizeof(portal.code));
    if (!body) goto wipe_portal;
    char *payload = cJSON_PrintUnformatted(body);
    cJSON_Delete(body);
    if (!payload) goto wipe_portal;

    esp_http_client_config_t cfg = {
        .url = url,
        .method = HTTP_METHOD_POST,
        .timeout_ms = HTTP_TIMEOUT_MS,
    };
    esp_http_client_handle_t http = esp_http_client_init(&cfg);
    if (http) {
        esp_http_client_set_header(http, "Content-Type", "application/json");
        esp_http_client_set_post_field(http, payload, strlen(payload));
        esp_err_t err = esp_http_client_perform(http);
        int status = esp_http_client_get_status_code(http);
        ESP_LOGI(TAG, "POST status=%d err=%s", status, esp_err_to_name(err));
        /* HTTP 200 is the delivery contract (anything else is 4xx with a
         * fixed-shape body). The body adds no signal, so it is deliberately
         * not read: after perform() the transport may already be drained. */
        if (err == ESP_OK && status == 200) ok = true;
        esp_http_client_cleanup(http);
    }
    mbedtls_platform_zeroize(payload, strlen(payload));
    free(payload);
wipe_portal:
    mbedtls_platform_zeroize(&portal, sizeof(portal));
    ESP_LOGI(TAG, "delivery %s", ok ? "ok" : "failed");
    return ok;
}
