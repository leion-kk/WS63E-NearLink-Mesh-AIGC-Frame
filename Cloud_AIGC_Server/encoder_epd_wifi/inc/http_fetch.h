#ifndef __HTTP_FETCH_H_
#define __HTTP_FETCH_H_

/**
 * http_fetch.h
 * HTTP GET download module (lwip BSD socket)
 *
 * @param host      server IP, e.g. "10.161.194.88"
 * @param port      port, e.g. 8765
 * @param path      request path, e.g. "/static/inktime/xxx/latest.bin"
 * @param buf       receive buffer (caller allocates)
 * @param buf_size  buffer size
 * @param out_len   actual body bytes received (output)
 * @return 0=success, -1=failure
 */
/* 进度回调：(已接收字节, 总字节) */
typedef void (*http_progress_cb)(unsigned int received, unsigned int total);

int http_get(const char *host, unsigned short port, const char *path,
             unsigned char *buf, unsigned int buf_size, unsigned int *out_len,
             http_progress_cb progress_cb);

int http_post(const char *host, unsigned short port, const char *path,
              const char *content_type,
              const unsigned char *body, unsigned int body_len,
              unsigned char *resp_buf, unsigned int resp_size,
              unsigned int *out_len);

#endif
