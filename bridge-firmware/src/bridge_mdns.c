/* See bridge_mdns.h. */

#include "bridge_mdns.h"

#include <string.h>

#include "esp_log.h"
#include "esp_timer.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "lwip/inet.h"
#include "lwip/sockets.h"

static const char *TAG = "bridge.mdns";

#define MDNS_PORT 5353
#define MDNS_GROUP "224.0.0.251"
#define SERVICE_NAME "_emberprovision._tcp.local"
#define QUERY_INTERVAL_MS 500
#define RECV_TIMEOUT_MS 250

static int dns_encode_name(const char *name, uint8_t *buf, int buf_len) {
    int pos = 0;
    const char *p = name;
    while (*p) {
        const char *dot = strchr(p, '.');
        int ll = dot ? (int)(dot - p) : (int)strlen(p);
        if (ll > 63 || pos + 1 + ll >= buf_len) return -1;
        buf[pos++] = (uint8_t)ll;
        memcpy(&buf[pos], p, ll);
        pos += ll;
        p += ll + (dot ? 1 : 0);
    }
    if (pos + 1 > buf_len) return -1;
    buf[pos++] = 0;
    return pos;
}

/* Returns bytes consumed from the packet at the original pos, or -1. */
static int dns_decode_name(const uint8_t *pkt, int pkt_len, int pos,
                           char *out, int out_len) {
    int out_pos = 0, start = pos, jumped = 0, bytes = 0, max = 20;
    while (pos < pkt_len && max-- > 0) {
        uint8_t len = pkt[pos];
        if (len == 0) { if (!jumped) bytes = pos - start + 1; break; }
        if ((len & 0xC0) == 0xC0) {
            if (pos + 1 >= pkt_len) return -1;
            if (!jumped) bytes = pos - start + 2;
            pos = ((len & 0x3F) << 8) | pkt[pos + 1];
            jumped = 1; continue;
        }
        pos++;
        if (pos + len > pkt_len) return -1;
        if (out_pos > 0 && out_pos < out_len - 1) out[out_pos++] = '.';
        int c = len;
        if (out_pos + c >= out_len) c = out_len - out_pos - 1;
        if (c > 0) { memcpy(out + out_pos, pkt + pos, c); out_pos += c; }
        pos += len;
    }
    if (out_len > 0) out[out_pos < out_len ? out_pos : out_len - 1] = '\0';
    return bytes > 0 ? bytes : -1;
}

static void txt_copy_value(const char *entry, const char *key,
                           char *dst, size_t dst_len) {
    size_t kl = strlen(key);
    if (dst[0] || strncasecmp(entry, key, kl) != 0 || entry[kl] != '=') return;
    snprintf(dst, dst_len, "%s", entry + kl + 1);
}

static void parse_txt(const uint8_t *rdata, int rdlen, bridge_portal_t *out) {
    char entry[128];
    int tp = 0;
    while (tp < rdlen) {
        uint8_t tl = rdata[tp++];
        if (tp + tl > rdlen) break;
        int c = tl < (int)sizeof(entry) - 1 ? tl : (int)sizeof(entry) - 1;
        memcpy(entry, rdata + tp, c);
        entry[c] = '\0';
        tp += tl;
        txt_copy_value(entry, "code", out->code, sizeof(out->code));
        txt_copy_value(entry, "node", out->node, sizeof(out->node));
        txt_copy_value(entry, "ble", out->ble, sizeof(out->ble));
    }
}

static bool resolve_complete(const bridge_portal_t *out) {
    return out->ip[0] && out->port && out->code[0];
}

static void parse_mdns_response(const uint8_t *pkt, int len,
                                char *instance, size_t instance_len,
                                char *target, size_t target_len,
                                bridge_portal_t *out) {
    if (len < 12 || (pkt[2] & 0x80) == 0) return;  /* responses only */
    int qdcount = (pkt[4] << 8) | pkt[5];
    int total = ((pkt[6] << 8) | pkt[7]) + ((pkt[8] << 8) | pkt[9]) +
                ((pkt[10] << 8) | pkt[11]);
    int pos = 12;
    for (int q = 0; q < qdcount && pos < len; q++) {
        char skip[128];
        int n = dns_decode_name(pkt, len, pos, skip, sizeof(skip));
        if (n < 0) return;
        pos += n + 4;
    }
    for (int rr = 0; rr < total && pos < len; rr++) {
        char rname[128];
        int nb = dns_decode_name(pkt, len, pos, rname, sizeof(rname));
        if (nb < 0) break;
        pos += nb;
        if (pos + 10 > len) break;
        uint16_t rtype = (pkt[pos] << 8) | pkt[pos + 1];
        uint16_t rdlen = (pkt[pos + 8] << 8) | pkt[pos + 9];
        pos += 10;
        if (pos + rdlen > len) break;

        if (rtype == 12) {  /* PTR: service -> instance */
            if (!instance[0] &&
                dns_decode_name(pkt, len, pos, instance, instance_len) > 0) {
                ESP_LOGI(TAG, "instance %s", instance);
            }
        } else if (rtype == 33 && rdlen >= 6) {  /* SRV: port + target */
            if (instance[0] && strcasecmp(rname, instance) == 0 && !out->port) {
                out->port = (pkt[pos + 4] << 8) | pkt[pos + 5];
                if (dns_decode_name(pkt, len, pos + 6, target, target_len) < 0)
                    target[0] = '\0';
                ESP_LOGI(TAG, "srv port=%u target=%s", out->port, target);
            }
        } else if (rtype == 16) {  /* TXT: code/node/ble */
            if (instance[0] && strcasecmp(rname, instance) == 0)
                parse_txt(pkt + pos, rdlen, out);
        } else if (rtype == 1 && rdlen == 4) {  /* A: target -> IPv4 */
            if (!out->ip[0] && target[0] && strcasecmp(rname, target) == 0) {
                snprintf(out->ip, sizeof(out->ip), "%d.%d.%d.%d",
                         pkt[pos], pkt[pos + 1], pkt[pos + 2], pkt[pos + 3]);
                ESP_LOGI(TAG, "portal at %s:%u", out->ip, out->port);
            }
        }
        pos += rdlen;
    }
}

bool bridge_mdns_resolve_portal(bridge_portal_t *out, int timeout_ms) {
    memset(out, 0, sizeof(*out));
    char instance[96] = {0};
    char target[64] = {0};

    int sock = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    if (sock < 0) { ESP_LOGW(TAG, "socket failed"); return false; }

    int reuse = 1;
    setsockopt(sock, SOL_SOCKET, SO_REUSEADDR, &reuse, sizeof(reuse));
    struct sockaddr_in ba = { .sin_family = AF_INET,
                              .sin_port = htons(MDNS_PORT),
                              .sin_addr.s_addr = htonl(INADDR_ANY) };
    if (bind(sock, (struct sockaddr *)&ba, sizeof(ba)) != 0) {
        ESP_LOGW(TAG, "bind :5353 failed");
        close(sock);
        return false;
    }
    struct ip_mreq mr = { .imr_multiaddr.s_addr = inet_addr(MDNS_GROUP),
                          .imr_interface.s_addr = htonl(INADDR_ANY) };
    setsockopt(sock, IPPROTO_IP, IP_ADD_MEMBERSHIP, &mr, sizeof(mr));
    struct timeval tv = { .tv_sec = 0, .tv_usec = RECV_TIMEOUT_MS * 1000 };
    setsockopt(sock, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));

    struct sockaddr_in dest = { .sin_family = AF_INET,
                                .sin_port = htons(MDNS_PORT),
                                .sin_addr.s_addr = inet_addr(MDNS_GROUP) };
    uint8_t qbuf[128];
    memset(qbuf, 0, 12);
    qbuf[5] = 1;  /* QDCOUNT = 1 */
    int nl = dns_encode_name(SERVICE_NAME, qbuf + 12, sizeof(qbuf) - 16);
    int qlen = 0;
    if (nl > 0) {
        int off = 12 + nl;
        qbuf[off] = 0; qbuf[off + 1] = 12;      /* PTR */
        qbuf[off + 2] = 0x80; qbuf[off + 3] = 1; /* QU + IN */
        qlen = off + 4;
    }

    int64_t deadline = esp_timer_get_time() + (int64_t)timeout_ms * 1000;
    int64_t next_query = 0;
    uint8_t rbuf[1024];
    while (esp_timer_get_time() < deadline && !resolve_complete(out)) {
        int64_t now = esp_timer_get_time();
        if (qlen > 0 && now >= next_query) {
            sendto(sock, qbuf, qlen, 0,
                   (struct sockaddr *)&dest, sizeof(dest));
            next_query = now + (int64_t)QUERY_INTERVAL_MS * 1000;
        }
        int n = recvfrom(sock, rbuf, sizeof(rbuf), 0, NULL, NULL);
        if (n > 0) parse_mdns_response(rbuf, n, instance, sizeof(instance),
                                       target, sizeof(target), out);
        else vTaskDelay(pdMS_TO_TICKS(20));
    }

    setsockopt(sock, IPPROTO_IP, IP_DROP_MEMBERSHIP, &mr, sizeof(mr));
    close(sock);
    bool ok = resolve_complete(out);
    ESP_LOGI(TAG, "resolve %s (ip=%s port=%u code_len=%d)",
             ok ? "ok" : "failed", out->ip, out->port,
             (int)strlen(out->code));
    return ok;
}
