#ifndef ANDROID_DNSSD_H
#define ANDROID_DNSSD_H

#ifdef __cplusplus
extern "C" {
#endif

/* service: DNSSD_SERVICE_RAOP (0) or DNSSD_SERVICE_AIRPLAY (1) */
typedef void (*android_dnssd_register_fn)(int service, const char *name, unsigned short port,
                                          int count, const char **keys, const char **values);
typedef void (*android_dnssd_unregister_fn)(int service);

void android_dnssd_set_callbacks(android_dnssd_register_fn reg, android_dnssd_unregister_fn unreg);

#ifdef __cplusplus
}
#endif
#endif
