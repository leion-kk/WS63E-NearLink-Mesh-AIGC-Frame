/**
 * inktime_wifi.c
 * WiFi STA connect module
 * Refactored from sta_sample.c, wrapped as callable function
 */

#include "inktime_wifi.h"
#include "lwip/netifapi.h"
#include "lwip/ip_addr.h"
#include "wifi_hotspot.h"
#include "wifi_hotspot_config.h"
#include "td_base.h"
#include "td_type.h"
#include "stdlib.h"
#include "cmsis_os2.h"
#include "soc_osal.h"

#define WIFI_IFNAME_MAX_SIZE             16
#define WIFI_MAX_SSID_LEN                33
#define WIFI_SCAN_AP_LIMIT               64
#define WIFI_MAC_LEN                     6
#define WIFI_LOG                         "[INK_WIFI]"
#ifndef EPD_HUG_WIFI_SSID
#define EPD_HUG_WIFI_SSID "HP"
#endif

#ifndef EPD_HUG_WIFI_KEY
#define EPD_HUG_WIFI_KEY "11111111"
#endif

#define WIFI_SCAN_EXPECT_SSID            EPD_HUG_WIFI_SSID
#define WIFI_NOT_AVALLIABLE              0
#define WIFI_GET_IP_MAX_COUNT            300

enum {
    WIFI_STATE_INIT = 0,
    WIFI_STATE_SCANING,
    WIFI_STATE_SCAN_DONE,
    WIFI_STATE_FOUND_TARGET,
    WIFI_STATE_CONNECTING,
    WIFI_STATE_CONNECT_DONE,
    WIFI_STATE_GET_IP,
};

static unsigned int g_wifi_state = WIFI_STATE_INIT;

static void wifi_scan_cb(int state, int size)
{
    (void)state;
    (void)size;
    osal_printk("%s::Scan done.\r\n", WIFI_LOG);
    g_wifi_state = WIFI_STATE_SCAN_DONE;
}

static void wifi_conn_cb(int state, const wifi_linked_info_stru *info, int reason_code)
{
    (void)info;
    (void)reason_code;
    if (state == WIFI_NOT_AVALLIABLE) {
        osal_printk("%s::Connect fail, retry.\r\n", WIFI_LOG);
        g_wifi_state = WIFI_STATE_INIT;
    } else {
        osal_printk("%s::Connect success.\r\n", WIFI_LOG);
        g_wifi_state = WIFI_STATE_CONNECT_DONE;
    }
}

static wifi_event_stru wifi_event_cb = {
    .wifi_event_connection_changed = wifi_conn_cb,
    .wifi_event_scan_state_changed = wifi_scan_cb,
};

static int get_match_network(wifi_sta_config_stru *bss)
{
    unsigned int num = WIFI_SCAN_AP_LIMIT;
    const char expected_ssid[] = WIFI_SCAN_EXPECT_SSID;
    const char key[] = EPD_HUG_WIFI_KEY;
    int find = 0;
    unsigned int i;

    unsigned int scan_len = sizeof(wifi_scan_info_stru) * WIFI_SCAN_AP_LIMIT;
    wifi_scan_info_stru *result = osal_kmalloc(scan_len, 0);
    if (result == NULL) return -1;

    memset(result, 0, scan_len);
    if (wifi_sta_get_scan_info(result, &num) != 0) {
        osal_kfree(result);
        return -1;
    }

    for (i = 0; i < num; i++) {
        if (strlen(expected_ssid) == strlen((const char *)result[i].ssid) &&
            memcmp(expected_ssid, result[i].ssid, strlen(expected_ssid)) == 0) {
            find = 1;
            break;
        }
    }

    if (!find) {
        osal_kfree(result);
        return -1;
    }

    memcpy(bss->ssid, expected_ssid, strlen(expected_ssid));
    memcpy(bss->bssid, result[i].bssid, WIFI_MAC_LEN);
    bss->security_type = result[i].security_type;
    memcpy(bss->pre_shared_key, key, strlen(key));
    bss->ip_type = 1;
    osal_kfree(result);
    return 0;
}

static int check_dhcp(struct netif *netif_p, unsigned int *wait_count)
{
    if (!ip_addr_isany(&(netif_p->ip_addr)) && *wait_count <= WIFI_GET_IP_MAX_COUNT) {
        osal_printk("%s::DHCP success.\r\n", WIFI_LOG);
        return 0;
    }
    if (*wait_count > WIFI_GET_IP_MAX_COUNT) {
        osal_printk("%s::DHCP timeout, retry.\r\n", WIFI_LOG);
        *wait_count = 0;
        g_wifi_state = WIFI_STATE_INIT;
    }
    return -1;
}

static int sta_scan(void)
{
    wifi_scan_params_stru scan_params = {0};
    memcpy(scan_params.ssid, WIFI_SCAN_EXPECT_SSID, strlen(WIFI_SCAN_EXPECT_SSID) + 1);
    scan_params.scan_type = WIFI_SSID_SCAN;
    scan_params.ssid_len = strlen(WIFI_SCAN_EXPECT_SSID);
    scan_params.ssid[scan_params.ssid_len] = '\0';
    return wifi_sta_scan_advance(&scan_params);
}

int inktime_wifi_connect(void)
{
    char ifname[] = "wlan0";
    wifi_sta_config_stru expected_bss = {0};
    struct netif *netif_p = NULL;
    unsigned int wait_count = 0;

    if (wifi_register_event_cb(&wifi_event_cb) != 0) {
        osal_printk("%s::event cb register fail.\r\n", WIFI_LOG);
        return -1;
    }
    osal_printk("%s::event cb registered.\r\n", WIFI_LOG);

    while (wifi_is_wifi_inited() == 0) {
        osDelay(10);
    }
    osal_printk("%s::wifi init done.\r\n", WIFI_LOG);

    if (wifi_sta_enable() != 0) {
        osal_printk("%s::sta enable fail.\r\n", WIFI_LOG);
        return -1;
    }
    osal_printk("%s::sta enabled.\r\n", WIFI_LOG);

    do {
        osDelay(1);
        if (g_wifi_state == WIFI_STATE_INIT) {
            g_wifi_state = WIFI_STATE_SCANING;
            if (sta_scan() != 0) {
                g_wifi_state = WIFI_STATE_INIT;
                continue;
            }
        } else if (g_wifi_state == WIFI_STATE_SCAN_DONE) {
            if (get_match_network(&expected_bss) != 0) {
                osal_printk("%s::AP not found, retry.\r\n", WIFI_LOG);
                g_wifi_state = WIFI_STATE_INIT;
                continue;
            }
            g_wifi_state = WIFI_STATE_FOUND_TARGET;
        } else if (g_wifi_state == WIFI_STATE_FOUND_TARGET) {
            g_wifi_state = WIFI_STATE_CONNECTING;
            if (wifi_sta_connect(&expected_bss) != 0) {
                g_wifi_state = WIFI_STATE_INIT;
                continue;
            }
        } else if (g_wifi_state == WIFI_STATE_CONNECT_DONE) {
            g_wifi_state = WIFI_STATE_GET_IP;
            netif_p = netifapi_netif_find(ifname);
            if (netif_p == NULL || netifapi_dhcp_start(netif_p) != 0) {
                osal_printk("%s::DHCP start fail, retry.\r\n", WIFI_LOG);
                g_wifi_state = WIFI_STATE_INIT;
                continue;
            }
        } else if (g_wifi_state == WIFI_STATE_GET_IP) {
            if (check_dhcp(netif_p, &wait_count) == 0) {
                break;
            }
            wait_count++;
        }
    } while (1);

    osal_printk("%s::WiFi connected!\r\n", WIFI_LOG);
    return 0;
}
