/*
 * Android backend for UxPlay's dnssd interface (lib/dnssd.h).
 *
 * UxPlay normally registers its _raop._tcp / _airplay._tcp services through Avahi,
 * Bonjour or its own mdnsd. On Android the system already runs an mDNS responder that
 * apps reach through NsdManager, so this backend only builds the TXT records (with the
 * same keys and values as lib/dns_sd/dns_sd.c) and hands them to Kotlin, which registers
 * them. The raw TXT bytes are also kept, because the RAOP /info handler serves them.
 */

#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <assert.h>

#include "dnssd.h"
#include "dnssdint.h"
#include "global.h"
#include "utils.h"
#include "android_dnssd.h"

#define MAX_TXT_ENTRIES 32
#define MAX_KEY 32
#define MAX_VALUE 256
#define MAX_WIRE 2048
#define MAX_SERVNAME 256

typedef struct {
    int count;
    char keys[MAX_TXT_ENTRIES][MAX_KEY];
    char values[MAX_TXT_ENTRIES][MAX_VALUE];
    unsigned char wire[MAX_WIRE];
    int wire_len;
    int registered;
} txt_record_t;

typedef struct dnssd_private_s {
    txt_record_t raop;
    txt_record_t airplay;
} dnssd_private_t;

static android_dnssd_register_fn g_register_fn = NULL;
static android_dnssd_unregister_fn g_unregister_fn = NULL;

void android_dnssd_set_callbacks(android_dnssd_register_fn reg, android_dnssd_unregister_fn unreg) {
    g_register_fn = reg;
    g_unregister_fn = unreg;
}

static void txt_reset(txt_record_t *txt) {
    txt->count = 0;
    txt->wire_len = 0;
}

static void txt_add(txt_record_t *txt, const char *key, const char *value) {
    size_t klen = strlen(key);
    size_t vlen = strlen(value);
    if (txt->count >= MAX_TXT_ENTRIES || klen >= MAX_KEY || vlen >= MAX_VALUE) return;
    size_t entry = klen + 1 + vlen;
    if (entry > 255 || txt->wire_len + 1 + (int) entry > MAX_WIRE) return;

    memcpy(txt->keys[txt->count], key, klen + 1);
    memcpy(txt->values[txt->count], value, vlen + 1);
    txt->count++;

    /* DNS TXT wire format: <len>key=value ... */
    unsigned char *p = txt->wire + txt->wire_len;
    *p++ = (unsigned char) entry;
    memcpy(p, key, klen);
    p += klen;
    *p++ = '=';
    memcpy(p, value, vlen);
    txt->wire_len += 1 + (int) entry;
}

static void txt_publish(txt_record_t *txt, int service, const char *name, unsigned short port) {
    if (!g_register_fn) return;
    const char *keys[MAX_TXT_ENTRIES];
    const char *values[MAX_TXT_ENTRIES];
    for (int i = 0; i < txt->count; i++) {
        keys[i] = txt->keys[i];
        values[i] = txt->values[i];
    }
    g_register_fn(service, name, port, txt->count, keys, values);
    txt->registered = 1;
}

static void txt_withdraw(txt_record_t *txt, int service) {
    if (txt->registered && g_unregister_fn) {
        g_unregister_fn(service);
    }
    txt->registered = 0;
}

void *dnssd_private_init(dnssd_t *dnssd_public, int *error) {
    (void) dnssd_public;
    if (error) *error = DNSSD_ERROR_NOERROR;
    dnssd_private_t *priv = (dnssd_private_t *) calloc(1, sizeof(dnssd_private_t));
    if (!priv && error) *error = DNSSD_ERROR_OUTOFMEM;
    return priv;
}

void dnssd_private_unregister(void *dnssd_private) {
    dnssd_private_t *priv = (dnssd_private_t *) dnssd_private;
    if (!priv) return;
    txt_withdraw(&priv->airplay, DNSSD_SERVICE_AIRPLAY);
    txt_withdraw(&priv->raop, DNSSD_SERVICE_RAOP);
}

void dnssd_private_destroy(void *dnssd_private) {
    if (!dnssd_private) return;
    dnssd_private_unregister(dnssd_private);
    free(dnssd_private);
}

static const char *pk_or_empty(dnssd_t *d) {
    return d->pk ? d->pk : "";
}

int dnssd_register_raop(dnssd_t *dnssd_public, unsigned short port) {
    assert(dnssd_public && dnssd_public->dnssd_private);
    dnssd_private_t *priv = (dnssd_private_t *) dnssd_public->dnssd_private;
    char servname[MAX_SERVNAME];
    char features[22] = {0};

    txt_withdraw(&priv->raop, DNSSD_SERVICE_RAOP);
    txt_reset(&priv->raop);

    snprintf(features, sizeof(features), "0x%X,0x%X", dnssd_public->features1, dnssd_public->features2);

    if (utils_hwaddr_raop(servname, sizeof(servname), dnssd_public->hw_addr, dnssd_public->hw_addr_len) < 0) {
        return -1;
    }
    if (sizeof(servname) < strlen(servname) + 1 + dnssd_public->name_len + 1) {
        return -2;
    }
    strncat(servname, "@", sizeof(servname) - strlen(servname) - 1);
    strncat(servname, dnssd_public->name, sizeof(servname) - strlen(servname) - 1);

    txt_record_t *t = &priv->raop;
    txt_add(t, "ch", RAOP_CH);
    txt_add(t, "cn", RAOP_CN);
    txt_add(t, "da", RAOP_DA);
    txt_add(t, "et", RAOP_ET);
    txt_add(t, "vv", RAOP_VV);
    txt_add(t, "ft", features);
    txt_add(t, "am", GLOBAL_MODEL);
    txt_add(t, "md", RAOP_MD);
    txt_add(t, "rhd", RAOP_RHD);
    switch (dnssd_public->pin_pw) {
    case 1:
        txt_add(t, "pw", "true");
        txt_add(t, "sf", "0x8c");
        break;
    case 2:
    case 3:
        txt_add(t, "pw", "true");
        txt_add(t, "sf", "0x84");
        break;
    default:
        txt_add(t, "pw", "false");
        txt_add(t, "sf", RAOP_SF);
        break;
    }
    txt_add(t, "sr", RAOP_SR);
    txt_add(t, "ss", RAOP_SS);
    txt_add(t, "sv", RAOP_SV);
    txt_add(t, "tp", RAOP_TP);
    txt_add(t, "txtvers", RAOP_TXTVERS);
    txt_add(t, "vs", RAOP_VS);
    txt_add(t, "vn", RAOP_VN);
    txt_add(t, "pk", pk_or_empty(dnssd_public));

    txt_publish(t, DNSSD_SERVICE_RAOP, servname, port);
    return 0;
}

int dnssd_register_airplay(dnssd_t *dnssd_public, unsigned short port) {
    assert(dnssd_public && dnssd_public->dnssd_private);
    dnssd_private_t *priv = (dnssd_private_t *) dnssd_public->dnssd_private;
    char device_id[3 * MAX_HWADDR_LEN];
    char features[22] = {0};

    txt_withdraw(&priv->airplay, DNSSD_SERVICE_AIRPLAY);
    txt_reset(&priv->airplay);

    snprintf(features, sizeof(features), "0x%X,0x%X", dnssd_public->features1, dnssd_public->features2);

    if (utils_hwaddr_airplay(device_id, sizeof(device_id), dnssd_public->hw_addr, dnssd_public->hw_addr_len) < 0) {
        return -1;
    }

    txt_record_t *t = &priv->airplay;
    txt_add(t, "deviceid", device_id);
    txt_add(t, "features", features);
    txt_add(t, "pw", dnssd_public->pin_pw ? "true" : "false");
    txt_add(t, "flags", "0x4");
    txt_add(t, "model", GLOBAL_MODEL);
    txt_add(t, "pk", pk_or_empty(dnssd_public));
    txt_add(t, "pi", AIRPLAY_PI);
    txt_add(t, "srcvers", AIRPLAY_SRCVERS);
    txt_add(t, "vv", AIRPLAY_VV);

    txt_publish(t, DNSSD_SERVICE_AIRPLAY, dnssd_public->name, port);
    return 0;
}

const char *dnssd_get_raop_txt(dnssd_t *dnssd_public, int *length) {
    dnssd_private_t *priv = (dnssd_private_t *) dnssd_public->dnssd_private;
    *length = priv->raop.wire_len;
    return (const char *) priv->raop.wire;
}

const char *dnssd_get_airplay_txt(dnssd_t *dnssd_public, int *length) {
    dnssd_private_t *priv = (dnssd_private_t *) dnssd_public->dnssd_private;
    *length = priv->airplay.wire_len;
    return (const char *) priv->airplay.wire;
}

void dnssd_unregister_raop(dnssd_t *dnssd_public) {
    dnssd_private_t *priv = (dnssd_private_t *) dnssd_public->dnssd_private;
    txt_withdraw(&priv->raop, DNSSD_SERVICE_RAOP);
}

void dnssd_unregister_airplay(dnssd_t *dnssd_public) {
    dnssd_private_t *priv = (dnssd_private_t *) dnssd_public->dnssd_private;
    txt_withdraw(&priv->airplay, DNSSD_SERVICE_AIRPLAY);
}

int dnssd_get_service_fd(dnssd_t *dnssd, int service) {
    (void) dnssd; (void) service;
    return -1;
}

int dnssd_process_service(dnssd_t *dnssd, int service) {
    (void) dnssd; (void) service;
    return -1;
}

void dnssd_error_text(int *error, const char *appname) {
    (void) appname;
    fprintf(stderr, "android dnssd error %d\n", error ? *error : 0);
}
