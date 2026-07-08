/**
 * @file    main.c
 * @brief   encoder_epd 鈥?缂栫爜鍣ㄦ帶鍒禣LED鑿滃崟锛岄€夋嫨鍚庨┍鍔ㄥⅷ姘村睆
 */

#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <stdbool.h>
#include "encoder_epd.h"
#include "ch2_oled.h"
#include "app_init.h"
#include "soc_osal.h"
#include "osal_task.h"
#include "watchdog.h"
#include "gpio.h"
#include "pinctrl.h"



#include "epd_7in_baremetal.h"
#include "ws63_hal_port.h"
#include "inktime_wifi.h"
#include "http_fetch.h"

#ifndef unused
#define unused(x) (void)(x)
#endif

#define EPD_CS_PIN        4
#define EPD_IMAGE_SIZE    192000
#define EPD_SERVER_IP     "192.168.137.1"
#define EPD_SERVER_PORT   8765
#define EPD_DOWNLOAD_KEY  "yourdownloadkey"

static ui_state_t g_current_state = STATE_MAIN_MENU;
static int8_t g_menu_index = 0;
static int8_t g_photo_index = 0;
static uint64_t g_epd_cooldown_ms = 0;
static uint8_t g_wifi_connected = 0;

/* GB2312 鏂囧瓧 */
static const uint8_t g_text_menu_0[] = {0xb1, 0xbe, 0xb5, 0xd8, 0xcd, 0xbc, 0xc6, 0xac, 0x00};  /* 鏈湴鍥剧墖 */
static const uint8_t g_text_menu_1[] = {0x41, 0x49, 0xb1, 0xda, 0xd6, 0xbd, 0x00};  /* AI澹佺焊 */
static const uint8_t g_text_menu_2[] = {0xd0, 0xc7, 0xc9, 0xc1, 0x2f, 0x57, 0x69, 0x46, 0x69, 0x00};  /* 鏄熼棯/WiFi */
static const uint8_t g_text_menu_3[] = {0xc6, 0xe4, 0xcb, 0xfb, 0x00};  /* 鍏朵粬 */
static const uint8_t g_text_back[] = {0xb7, 0xb5, 0xbb, 0xd8, 0x00};  /* 杩斿洖 */
static const uint8_t g_text_loading[] = {0xd5, 0xfd, 0xd4, 0xda, 0xbc, 0xd3, 0xd4, 0xd8, 0x2e, 0x2e, 0x2e, 0x00};  /* 姝ｅ湪鍔犺浇... */
static const uint8_t g_text_wifi_ok[] = {0x57, 0x69, 0x46, 0x69, 0x3a, 0x20, 0xd2, 0xd1, 0xc1, 0xac, 0xbd, 0xd3, 0x00};
static const uint8_t g_text_wifi_off[] = {0x57, 0x69, 0x46, 0x69, 0x3a, 0x20, 0xce, 0xb4, 0xc1, 0xac, 0xbd, 0xd3, 0x00};
static const uint8_t g_text_back_tips[] = {0xb0, 0xb4, 0xcf, 0xc2, 0x20, 0x61, 0x20, 0xbc, 0xfc, 0xb7, 0xb5, 0xbb, 0xd8, 0x00};

#define PHOTO_MENU_TOTAL_ITEMS  6

static void oled_draw_main_menu(uint8_t idx)
{
    (void)ch2_oled_fill_gray(0x0u);
    ch2_oled_set_font_style(CH2_OLED_SONG_STYLE16, (idx == 0) ? CH2_OLED_REVERSE : CH2_OLED_NORMAL);
    ch2_oled_draw_gb2312(10, 0, g_text_menu_0);
    ch2_oled_set_font_style(CH2_OLED_SONG_STYLE16, (idx == 1) ? CH2_OLED_REVERSE : CH2_OLED_NORMAL);
    ch2_oled_draw_gb2312(10, 16, g_text_menu_1);
    ch2_oled_set_font_style(CH2_OLED_SONG_STYLE16, (idx == 2) ? CH2_OLED_REVERSE : CH2_OLED_NORMAL);
    ch2_oled_draw_gb2312(10, 32, g_text_menu_2);
    ch2_oled_set_font_style(CH2_OLED_SONG_STYLE16, (idx == 3) ? CH2_OLED_REVERSE : CH2_OLED_NORMAL);
    ch2_oled_draw_gb2312(10, 48, g_text_menu_3);
}

static void oled_draw_photo_select(uint8_t idx)
{
    (void)ch2_oled_fill_gray(0x0u);
    ch2_oled_set_font_style(CH2_OLED_SONG_STYLE12, CH2_OLED_NORMAL);
    ch2_oled_draw_gb2312(5, 0, g_text_menu_0);

    uint8_t page_start = (idx / 3) * 3;
    uint8_t count = PHOTO_MENU_TOTAL_ITEMS - page_start;
    if (count > 3) count = 3;

    for (uint8_t i = 0; i < count; i++) {
        uint8_t item_idx = page_start + i;
        ch2_oled_set_font_style(CH2_OLED_SONG_STYLE12, (idx == item_idx) ? CH2_OLED_REVERSE : CH2_OLED_NORMAL);

        if (item_idx < 5) {
            uint8_t photo_text[] = {'-', ' ', 0xd5, 0xd5, 0xc6, 0xac, '0' + item_idx, 0x00};
            ch2_oled_draw_gb2312(10, 16 + i * 14, photo_text);
        } else {
            ch2_oled_draw_gb2312(10, 16 + i * 14, g_text_back);
        }
    }
}

static void oled_draw_loading(void)
{
    (void)ch2_oled_fill_gray(0x0u);
    ch2_oled_set_font_style(CH2_OLED_SONG_STYLE16, CH2_OLED_REVERSE);
    ch2_oled_draw_gb2312(10, 24, g_text_loading);
}

static void oled_draw_net_status(void)
{
    (void)ch2_oled_fill_gray(0x0u);
    ch2_oled_set_font_style(CH2_OLED_SONG_STYLE14, CH2_OLED_NORMAL);
    if (g_wifi_connected) {
        ch2_oled_set_font_style(CH2_OLED_SONG_STYLE14, CH2_OLED_REVERSE);
        ch2_oled_draw_gb2312(10, 20, g_text_wifi_ok);
    } else {
        ch2_oled_draw_gb2312(10, 20, g_text_wifi_off);
    }
    ch2_oled_set_font_style(CH2_OLED_SONG_STYLE12, CH2_OLED_NORMAL);
    ch2_oled_draw_gb2312(5, 52, g_text_back_tips);
}

static void oled_draw_other(void)
{
    (void)ch2_oled_fill_gray(0x0u);
    ch2_oled_set_font_style(CH2_OLED_SONG_STYLE12, CH2_OLED_NORMAL);
    ch2_oled_draw_gb2312(5, 20, g_text_back_tips);
}

/* 涓嬭浇杩涘害 */
static void http_progress_callback(unsigned int received, unsigned int total)
{
    static unsigned int last_percent = 0xFFFFFFFF;
    if (total > 0) {
        unsigned int percent = received * 100 / total;
        if (percent / 5 != last_percent / 5) {
            last_percent = percent;
            ch2_oled_draw_progress_bar((uint8_t)percent);
        }
    }
}

static void oled_restore(void)
{
    uapi_pin_set_mode((pin_t)9, (pin_mode_t)0);
    uapi_pin_set_mode((pin_t)12, (pin_mode_t)0);
    uapi_gpio_set_dir((pin_t)9, GPIO_DIRECTION_OUTPUT);
    uapi_gpio_set_dir((pin_t)12, GPIO_DIRECTION_OUTPUT);
    uapi_gpio_set_val((pin_t)9, 0);
    uapi_gpio_set_val((pin_t)12, 0);
    ch2_oled_force_start();
}

static void epd_display_photo(int photo_idx)
{
    static const char *paths[] = {
        "/static/inktime/" EPD_DOWNLOAD_KEY "/photo_0.bin",
        "/static/inktime/" EPD_DOWNLOAD_KEY "/photo_1.bin",
        "/static/inktime/" EPD_DOWNLOAD_KEY "/photo_2.bin",
        "/static/inktime/" EPD_DOWNLOAD_KEY "/photo_3.bin",
        "/static/inktime/" EPD_DOWNLOAD_KEY "/photo_4.bin",
        "/static/inktime/" EPD_DOWNLOAD_KEY "/aigc_latest.bin"
    };

    if (photo_idx < 0 || photo_idx > 5) return;

    oled_draw_loading();
    osal_printk("[EPD] 鐓х墖 %d锛屽紑濮媆r\n", photo_idx);

    uapi_pin_set_mode((pin_t)EPD_CS_PIN, (pin_mode_t)2);
    uapi_gpio_set_dir((pin_t)EPD_CS_PIN, GPIO_DIRECTION_OUTPUT);
    uapi_gpio_set_val((pin_t)EPD_CS_PIN, 0);

    WS63_Hardware_Init();
    if (!WS63_Hardware_IsReady()) {
        uapi_gpio_set_val((pin_t)EPD_CS_PIN, 1);
        oled_restore();
        return;
    }
    EPD_4IN_Init();
    osal_msleep(100);

    oled_restore();

    if (!g_wifi_connected) {
        if (inktime_wifi_connect() != 0) {
            uapi_gpio_set_val((pin_t)EPD_CS_PIN, 1);
            oled_restore();
            return;
        }
        g_wifi_connected = 1;
    }

    static uint8_t epd_buf[EPD_IMAGE_SIZE];
    unsigned int bin_len = 0;

    if (http_get(EPD_SERVER_IP, EPD_SERVER_PORT, paths[photo_idx],
                 epd_buf, EPD_IMAGE_SIZE, &bin_len, http_progress_callback) != 0) {
        uapi_gpio_set_val((pin_t)EPD_CS_PIN, 1);
        oled_restore();
        return;
    }
    if (bin_len != EPD_IMAGE_SIZE) {
        uapi_gpio_set_val((pin_t)EPD_CS_PIN, 1);
        oled_restore();
        return;
    }

    EPD_4IN_Display(epd_buf);
    uapi_gpio_set_val((pin_t)EPD_CS_PIN, 1);
    oled_restore();
    g_epd_cooldown_ms = (uint64_t)osal_get_jiffies() + 1000;
}

static void state_machine_process(encoder_event_t event)
{
    switch (g_current_state) {
        case STATE_MAIN_MENU:
            if (event == ENCODER_EVENT_CCW) {
                g_menu_index--;
                if (g_menu_index < 0) g_menu_index = 3;
                oled_draw_main_menu(g_menu_index);
            } else if (event == ENCODER_EVENT_CW) {
                g_menu_index++;
                if (g_menu_index > 3) g_menu_index = 0;
                oled_draw_main_menu(g_menu_index);
            } else if (event == ENCODER_EVENT_PRESS) {
                switch (g_menu_index) {
                    case 0:
                        g_current_state = STATE_PHOTO_SELECT;
                        g_photo_index = 0;
                        oled_draw_photo_select(g_photo_index);
                        break;
                    case 1:
                        oled_draw_loading();
                        epd_display_photo(5);
                        oled_draw_main_menu(g_menu_index);
                        break;
                    case 2:
                        g_current_state = STATE_NET_STATUS;
                        oled_draw_net_status();
                        break;
                    case 3:
                        g_current_state = STATE_OTHER;
                        oled_draw_other();
                        break;
                }
            }
            break;

        case STATE_PHOTO_SELECT:
            if (event == ENCODER_EVENT_CCW) {
                g_photo_index--;
                if (g_photo_index < 0) g_photo_index = PHOTO_MENU_TOTAL_ITEMS - 1;
                oled_draw_photo_select(g_photo_index);
            } else if (event == ENCODER_EVENT_CW) {
                g_photo_index++;
                if (g_photo_index >= PHOTO_MENU_TOTAL_ITEMS) g_photo_index = 0;
                oled_draw_photo_select(g_photo_index);
            } else if (event == ENCODER_EVENT_PRESS) {
                if (g_photo_index == PHOTO_MENU_TOTAL_ITEMS - 1) {
                    g_current_state = STATE_MAIN_MENU;
                    oled_draw_main_menu(g_menu_index);
                } else {
                    epd_display_photo(g_photo_index);
                    g_current_state = STATE_MAIN_MENU;
                    oled_draw_main_menu(g_menu_index);
                }
            }
            break;

        case STATE_NET_STATUS:
        case STATE_OTHER:
            if (event == ENCODER_EVENT_PRESS) {
                g_current_state = STATE_MAIN_MENU;
                oled_draw_main_menu(g_menu_index);
            }
            break;

        default:
            break;
    }
}

static void *encoder_epd_task(const char *arg)
{
    unused(arg);
    uapi_watchdog_disable();

    /* 鍚姩寤舵椂锛岀瓑寰呯數婧愮ǔ瀹?*/
    osal_msleep(500);

    /* 缂栫爜鍣ㄥ垵濮嬪寲锛堝け璐ヤ笉闃诲锛屽彲鍚姩鍚庢彃绾匡級 */
    errcode_t ret = encoder_init();
    if (ret != ERRCODE_SUCC) {
        osal_printk("[MAIN] 缂栫爜鍣ㄥけ璐? 0x%x锛屽惎鍔ㄥ悗鎻掔嚎\r\n", (unsigned)ret);
    } else {
        osal_printk("[MAIN] 缂栫爜鍣?OK\r\n");
    }

    /* OLED 鍒濆鍖栵紙澶辫触鍒欓噸璇?娆★級 */
    for (int i = 0; i < 3; i++) {
        ret = ch2_oled_init();
        if (ret == ERRCODE_SUCC) {
            osal_printk("[MAIN] OLED OK\r\n");
            break;
        }
        osal_printk("[MAIN] OLED 澶辫触: 0x%x锛岄噸璇?%d/3\r\n", (unsigned)ret, i + 1);
        osal_msleep(200);
    }

    if (ret != ERRCODE_SUCC) {
        osal_printk("[MAIN] OLED 鍒濆鍖栨渶缁堝け璐r\n");
        return NULL;
    }

    oled_draw_main_menu(g_menu_index);

    uint32_t idle_count = 0;

    while (1) {
        encoder_event_t event = encoder_get_event();
        if (event != ENCODER_EVENT_NONE) {
            idle_count = 0;
            uint64_t now = (uint64_t)osal_get_jiffies();
            if (now < g_epd_cooldown_ms) {
                continue;
            }
            state_machine_process(event);
        } else {
            idle_count++;
        }

        /* 姣?5 绉掓鏌ヤ竴娆?OLED 鐘舵€侊紝寮傚父鍒欒嚜鍔ㄦ仮澶?*/
        if (idle_count >= 500) {  /* 500 * 10ms = 5绉?*/
            idle_count = 0;
            if (!g_wifi_connected) {
                /* 闈?EPD 鎿嶄綔鏈熼棿锛屽畾鏈熸仮澶?OLED 寮曡剼 */
                oled_restore();
            }
        }

        osal_msleep(10);
    }

    return NULL;
}

static void encoder_epd_init_entry(void)
{
    static uint8_t s_armed;
    if (s_armed != 0) return;
    s_armed = 1;

    osal_task *h = NULL;
    osal_kthread_lock();
    h = osal_kthread_create((osal_kthread_handler)encoder_epd_task, NULL, "EPD_CTRL", 0x4000);
    if (h != NULL) {
        osal_kthread_set_priority(h, 24);
        osal_kfree(h);
    }
    osal_kthread_unlock();
}

app_run(encoder_epd_init_entry);