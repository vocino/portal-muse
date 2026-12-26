/* Bridge mDNS resolve: find the Portal's _emberprovision._tcp service.
 *
 * Sends PTR queries on 224.0.0.251:5353 and assembles the instance's
 * SRV (port/target), TXT (one-time code + node + ble name) and A (IPv4)
 * records. Raw sockets, no extra components; mirrors net_discovery.c.
 */
#pragma once

#include <stdbool.h>
#include <stdint.h>

typedef struct {
    char ip[16];     /* dotted quad, e.g. "192.168.4.79" */
    uint16_t port;   /* receiver TCP port */
    char code[16];   /* one-time TXT code (credential: never log the value) */
    char node[64];   /* TXT node, e.g. "gadget-emberportal" */
    char ble[32];    /* TXT ble name the Portal expects */
} bridge_portal_t;

/* Resolve until ip+port+code are all known or timeout_ms elapses. */
bool bridge_mdns_resolve_portal(bridge_portal_t *out, int timeout_ms);
