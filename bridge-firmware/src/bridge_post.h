/* Bridge delivery: POST provisioned tokens to the Portal receiver.
 *
 * Tokens live only in the caller's RAM buffers (provision_v2 args) and the
 * transient POST body, which is zeroized before release. Nothing is written
 * to NVS or the config store. Never logs tokens, codes, or bodies.
 */
#pragma once

#include <stdbool.h>

#include "bridge_mdns.h"

/* Both device tokens present. */
bool bridge_tokens_valid(const char *access_token, const char *refresh_token);

/* Resolve the Portal and POST /provision. All token/url args are RAM-only. */
bool bridge_deliver_to_portal(const char *access_token,
                              const char *refresh_token,
                              const char *username,
                              const char *api_url,
                              const char *api_url_v2,
                              const char *noise_host);
