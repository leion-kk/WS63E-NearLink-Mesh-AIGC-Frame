#ifndef ENCODER_EPD_H
#define ENCODER_EPD_H

#include <stdint.h>
#include "errcode.h"

#ifdef __cplusplus
extern "C" {
#endif

/*
 * encoder_epd — 编码器 + OLED + 墨水屏 合并项目
 *
 * OLED 引脚保持原有接线不变
 * EPD 改接到空闲引脚，避免冲突
 * GPIO_9 (MOSI) 用面包板分线给两个屏
 */

/* =========================
 * OLED 引脚（保持不变）
 * ========================= */
#define OLED_PIN_SCL     12u    /* GPIO_12 */
#define OLED_PIN_SDA      9u    /* GPIO_09: 与 EPD 共享 */
#define OLED_PIN_CS      10u    /* GPIO_10 */
#define OLED_PIN_DC      11u    /* GPIO_11 */
#define OLED_PIN_RST     14u    /* GPIO_14 */
#define OLED_PIN_FCS      6u    /* GPIO_06: 字库 Flash 片选 */
#define OLED_PIN_SOUT    13u    /* GPIO_13: 字库 Flash 数据 */

/* =========================
 * EPD 墨水屏引脚（改接到空闲引脚）
 * ========================= */
#define EPD_PIN_SCK       7u    /* GPIO_07: SPI 时钟 */
#define EPD_PIN_MOSI      9u    /* GPIO_09: SPI 数据（与 OLED 共享） */
#define EPD_PIN_CS        4u    /* GPIO_04: 片选 */
#define EPD_PIN_DC        5u    /* GPIO_05: 数据/命令 */
#define EPD_PIN_RST       8u    /* GPIO_08: 复位 */
#define EPD_PIN_BUSY      0u    /* GPIO_00: 忙信号 */
#define EPD_PIN_PWR       0u    /* GPIO_00: 电源控制（与 BUSY 共用） */

/* =========================
 * 编码器引脚
 * ========================= */
#define ENCODER_PIN_CLK   1u    /* GPIO_01 */
#define ENCODER_PIN_DT    2u    /* GPIO_02 */
#define ENCODER_PIN_SW    3u    /* GPIO_03 */
#define ENCODER_DEBOUNCE_MS 200u

/* =========================
 * 编码器事件
 * ========================= */
typedef enum {
    ENCODER_EVENT_NONE = 0,
    ENCODER_EVENT_CW,
    ENCODER_EVENT_CCW,
    ENCODER_EVENT_PRESS
} encoder_event_t;

/* =========================
 * UI 状态
 * ========================= */
typedef enum {
    STATE_MAIN_MENU = 0,
    STATE_PHOTO_SELECT,
    STATE_NET_STATUS,
    STATE_OTHER,
    STATE_MOOD_SELECT
} ui_state_t;

/* =========================
 * 函数声明
 * ========================= */
errcode_t encoder_init(void);
encoder_event_t encoder_get_event(void);
void encoder_clear_event(void);

#ifdef __cplusplus
}
#endif

#endif /* ENCODER_EPD_H */
