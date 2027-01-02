#import <Foundation/Foundation.h>
#import <Security/Security.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>
#include "attest.h"

int main(int argc, char **argv) {
    @autoreleasepool {
        alarm(PEER_TIMEOUT);
        setbuf(stdout, NULL);
        struct sockaddr_un addr = {.sun_family = AF_UNIX};
        if (argc != 2 || strlcpy(addr.sun_path, argv[1], sizeof addr.sun_path) >= sizeof addr.sun_path)
            return 20;
        int fd = socket(AF_UNIX, SOCK_STREAM, 0);
#if APP
        umask(0077);
        if (bind(fd, (struct sockaddr *)&addr, sizeof addr) || chmod(argv[1], 0600) || listen(fd, 1))
            { perror("listener"); return 21; }
        puts("ready");
        int listener = fd;
        fd = accept(listener, NULL, NULL);
        close(listener);
        if (fd < 0) return 22;
#else
        if (connect(fd, (struct sockaddr *)&addr, sizeof addr)) return 23;
#endif
        attest(fd, stdin, stdout);
#if APP
        BOOL grant = NO;
        for (;;) {
            int command = getchar();
            if (command == 'A') grant = YES; // private fixture input only
            else if (command == 'R') {
                if (write(fd, grant ? "Y" : "N", 1) != 1) return 25;
            } else return command == 'Q' ? 0 : 26;
        }
#else
        char reply;
        ssize_t n;
        while ((n = read(fd, &reply, 1)) == 1) puts(reply == 'Y' ? "synthetic" : "forbidden");
        return n == 0 ? 0 : 27;
#endif
    }
}
