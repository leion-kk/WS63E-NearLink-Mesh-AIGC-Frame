#include "app_init.h"
#include "cmsis_os2.h"
#include "osal_debug.h"
#include "soc_osal.h"
#include "stdio.h"

#include "epaper.h"
#include "image_receiver.h"
#include "jpeg_decoder.h"
#include "securec.h"
#include "watchdog.h"

#define SPI_TASK_STACK_SIZE 0x3000
#define SPI_TASK_PRIO (osPriority_t)(17)

static osal_semaphore       g_epaper_sem;
static volatile bool          g_epaper_busy = false;
static const uint8_t       *g_epaper_mesh_buf    = NULL;
static volatile uint32_t    g_epaper_mesh_buf_size = 0;
static volatile uint16_t    g_epaper_mesh_width  = 0;
static volatile uint16_t    g_epaper_mesh_height = 0;
static volatile uint8_t     g_epaper_mesh_mode   = 0;
static volatile uint32_t    g_epaper_mesh_data_size = 0;

void epaper_trigger_mesh_image(const uint8_t *buf, uint32_t buf_size,
                               uint16_t width, uint16_t height,
                               uint8_t mode, uint32_t data_size)
{
    g_epaper_mesh_buf       = buf;
    g_epaper_mesh_buf_size  = buf_size;
    g_epaper_mesh_width     = width;
    g_epaper_mesh_height    = height;
    g_epaper_mesh_mode      = mode;
    g_epaper_mesh_data_size = data_size;
    osal_sem_up(&g_epaper_sem);
}

bool epaper_is_busy(void)
{
    return g_epaper_busy;
}

static void *epaper_init_task(const char *arg)
{
    (void)arg;

    EPD_Init();
    EPD_sleep();

    while (1) {
        if (osal_sem_down(&g_epaper_sem) == OSAL_SUCCESS) {
            const uint8_t *buf    = g_epaper_mesh_buf;
            uint32_t       buf_sz = g_epaper_mesh_buf_size;
            uint16_t       width  = g_epaper_mesh_width;
            uint16_t       height = g_epaper_mesh_height;
            uint8_t        mode   = g_epaper_mesh_mode;
            uint32_t       data_size = g_epaper_mesh_data_size;

            if (buf != NULL) {
                printf("ePaper(7.3in): mesh image %ux%u mode=%d size=%lu\r\n",
                       width, height, mode, (unsigned long)data_size);
                g_epaper_busy = true;
                /* 尽早释放 DONE，避免长时间刷屏期间阻塞 BLE/拓扑；缓冲由 epaper_is_busy 保护 */
                image_receiver_reset();
                EPD_Init();
                if (mode == IMG_MODE_JPEG) {
                    uint32_t scratch_avail = (data_size < buf_sz) ?
                        (buf_sz - data_size) : 0;
                    const uint8_t *decode_buf = buf;
                    if (scratch_avail < JPEG_SCRATCH_SIZE &&
                        data_size <= IMG_RX_BUF_SIZE - JPEG_SCRATCH_SIZE) {
                        uint8_t *rx_buf = image_receiver_get_buffer_writable();
                        (void)memcpy_s(rx_buf, IMG_RX_BUF_SIZE, buf, data_size);
                        decode_buf = rx_buf;
                        scratch_avail = IMG_RX_BUF_SIZE - data_size;
                    }
                    if (jpeg_decode_stream_epd(decode_buf, data_size,
                                               (uint8_t *)decode_buf + data_size, scratch_avail)) {
                        EPD_refresh();
                    } else {
                        printf("ePaper: JPEG decode failed (need %ux%u)\r\n",
                               EPD_WIDTH, EPD_HEIGHT);
                    }
                    image_receiver_reset();
                } else if (mode == IMG_MODE_RAW) {
                    const uint32_t packed4 = EPD_FRAME_4BPP_BYTES;
                    const uint32_t packed1 = EPD_FRAME_1BPP_BYTES;

                    if (data_size == packed4 && width == EPD_WIDTH && height == EPD_HEIGHT) {
                        printf("ePaper: RAW head %02X %02X %02X %02X %02X %02X %02X %02X\r\n",
                               buf[0], buf[1], buf[2], buf[3], buf[4], buf[5], buf[6], buf[7]);
                        EPD_display((uint8_t *)buf);
                        image_receiver_reset();
                    } else if (data_size == packed4 && width == EPD_HEIGHT && height == EPD_WIDTH) {
                        EPD_display_4bpp(buf, width, height);
                        image_receiver_reset();
                    } else if (data_size == packed1 && width == EPD_WIDTH && height == EPD_HEIGHT) {
                        EPD_display_1bpp(buf, width, height);
                        image_receiver_reset();
                    } else if (data_size == packed1 && width == EPD_HEIGHT && height == EPD_WIDTH) {
                        EPD_display_1bpp(buf, width, height);
                        image_receiver_reset();
                    } else {
                        printf("ePaper: RAW unsupported w=%u h=%u bytes=%lu "
                               "(expect 4bpp %ux%u=%lu or %ux%u, 1bpp=%lu)\r\n",
                               width, height, (unsigned long)data_size,
                               EPD_WIDTH, EPD_HEIGHT, (unsigned long)packed4,
                               EPD_HEIGHT, EPD_WIDTH, (unsigned long)packed1);
                        image_receiver_reset();
                    }
                } else {
                    EPD_display_1bpp(buf, width, height);
                    image_receiver_reset();
                }
                EPD_sleep();
                printf("ePaper: display done\r\n");
                g_epaper_busy = false;
            }
        }
    }
    return NULL;
}

static void epaper_init_entry(void)
{
    osThreadAttr_t attr;

    if (osal_sem_binary_sem_init(&g_epaper_sem, 0) != OSAL_SUCCESS) {
        printf("Create ePaper semaphore fail.\r\n");
        return;
    }

    attr.name = "ePaperInitTask";
    attr.attr_bits = 0U;
    attr.cb_mem = NULL;
    attr.cb_size = 0U;
    attr.stack_mem = NULL;
    attr.stack_size = SPI_TASK_STACK_SIZE;
    attr.priority = SPI_TASK_PRIO;

    if (osThreadNew((osThreadFunc_t)epaper_init_task, NULL, &attr) == NULL) {
        printf("Create task ePaperInit fail.\r\n");
    }
}

app_run(epaper_init_entry);
