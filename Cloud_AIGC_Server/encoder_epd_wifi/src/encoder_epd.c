#include "encoder_epd.h"
#include "gpio.h"
#include "pinctrl.h"
#include "soc_osal.h"

static volatile encoder_event_t g_encoder_event = ENCODER_EVENT_NONE;
static volatile uint64_t g_sw_last_ms = 0;

static void encoder_clk_isr(pin_t pin, uintptr_t param)
{
    (void)pin;
    (void)param;
    gpio_level_t dt = uapi_gpio_get_val((pin_t)ENCODER_PIN_DT);
    g_encoder_event = (dt == GPIO_LEVEL_HIGH) ? ENCODER_EVENT_CW : ENCODER_EVENT_CCW;
}

static void encoder_sw_isr(pin_t pin, uintptr_t param)
{
    (void)pin;
    (void)param;
    uint64_t now = (uint64_t)osal_get_jiffies();
    if ((now - g_sw_last_ms) >= (uint64_t)ENCODER_DEBOUNCE_MS) {
        g_sw_last_ms = now;
        g_encoder_event = ENCODER_EVENT_PRESS;
    }
}

errcode_t encoder_init(void)
{
    errcode_t ret;

    ret = uapi_pin_set_mode((pin_t)ENCODER_PIN_CLK, (pin_mode_t)0);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_pin_set_mode((pin_t)ENCODER_PIN_DT, (pin_mode_t)0);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_pin_set_mode((pin_t)ENCODER_PIN_SW, (pin_mode_t)0);
    if (ret != ERRCODE_SUCC) return ret;

    /* GPIO_1/3 可能不支持上拉，失败不阻断 */
    ret = uapi_pin_set_pull((pin_t)ENCODER_PIN_CLK, PIN_PULL_TYPE_UP);
    ret = uapi_pin_set_pull((pin_t)ENCODER_PIN_DT, PIN_PULL_TYPE_UP);
    ret = uapi_pin_set_pull((pin_t)ENCODER_PIN_SW, PIN_PULL_TYPE_UP);

    ret = uapi_gpio_set_dir((pin_t)ENCODER_PIN_CLK, GPIO_DIRECTION_INPUT);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_gpio_set_dir((pin_t)ENCODER_PIN_DT, GPIO_DIRECTION_INPUT);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_gpio_set_dir((pin_t)ENCODER_PIN_SW, GPIO_DIRECTION_INPUT);
    if (ret != ERRCODE_SUCC) return ret;

    ret = uapi_gpio_register_isr_func((pin_t)ENCODER_PIN_CLK,
                                      GPIO_INTERRUPT_FALLING_EDGE,
                                      encoder_clk_isr);
    osal_printk("[ENC] isr CLK ret=0x%x\r\n", (unsigned)ret);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_gpio_enable_interrupt((pin_t)ENCODER_PIN_CLK);
    osal_printk("[ENC] enable CLK ret=0x%x\r\n", (unsigned)ret);
    if (ret != ERRCODE_SUCC) return ret;

    ret = uapi_gpio_register_isr_func((pin_t)ENCODER_PIN_SW,
                                      GPIO_INTERRUPT_FALLING_EDGE,
                                      encoder_sw_isr);
    osal_printk("[ENC] isr SW ret=0x%x\r\n", (unsigned)ret);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_gpio_enable_interrupt((pin_t)ENCODER_PIN_SW);
    osal_printk("[ENC] enable SW ret=0x%x\r\n", (unsigned)ret);
    if (ret != ERRCODE_SUCC) return ret;

    osal_printk("[ENC] init OK, CLK=%u DT=%u SW=%u\r\n", ENCODER_PIN_CLK, ENCODER_PIN_DT, ENCODER_PIN_SW);
    return ERRCODE_SUCC;
}

encoder_event_t encoder_get_event(void)
{
    encoder_event_t ev = g_encoder_event;
    g_encoder_event = ENCODER_EVENT_NONE;
    return ev;
}

void encoder_clear_event(void)
{
    g_encoder_event = ENCODER_EVENT_NONE;
}
