// One managed call per process. The test controller keeps the provider's evidence separately.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "librelang.h"

static char *line(void) {
    static char buffer[65536];
    if (!fgets(buffer, sizeof buffer, stdin) || !strchr(buffer, '\n')) exit(20);
    return buffer;
}

int main(void) {
    graal_isolatethread_t *thread;
    if (graal_create_isolate(NULL, NULL, &thread) ||
        relang_abi_version(thread) != 1 || relang_runner_abi_version(thread) != 1) return 21;
    char *config = line();
    long long handle = relang_runner_open(thread, config, (int)strlen(config));
    int code = handle < 0 ? (int)handle : 0;
    if (handle > 0) {
        char *request = line();
        code = relang_runner_call(thread, handle, request, (int)strlen(request));
    }
    int n = code ? relang_runner_last_error(thread, NULL, 0) : relang_runner_result(thread, handle, NULL, 0);
    if (n <= 0) return 23;
    char *bytes = malloc((size_t)n);
    if (!bytes) return 24;
    int copied = code ? relang_runner_last_error(thread, bytes, n)
                      : relang_runner_result(thread, handle, bytes, n);
    if (n != copied) return 25;
    printf("%d\n%.*s\n", code, n, bytes);
    fflush(stdout);
    free(bytes);
    if (handle > 0 && relang_runner_close(thread, handle)) return 26;
    return graal_tear_down_isolate(thread) ? 27 : 0;
}
