#ifndef LOG_BRIDGE_H
#define LOG_BRIDGE_H

/* Logs to logcat and to the in-app Diagnostics screen (the TV has no adb access). */

#define TVM_DEBUG 0
#define TVM_INFO 1
#define TVM_WARN 2
#define TVM_ERROR 3

void tvm_log(int level, const char *tag, const char *fmt, ...) __attribute__((format(printf, 3, 4)));

#endif
