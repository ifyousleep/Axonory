#include "anchor.h"

static NSString *hex(const unsigned char *bytes, size_t count) {
    NSMutableString *s = [NSMutableString string];
    for (size_t i = 0; i < count; i++) [s appendFormat:@"%02x", bytes[i]];
    return s;
}

static NSData *decode(NSString *s) {
    return [[NSData alloc] initWithBase64EncodedString:s options:0];
}

// Fixed ASCII prefix, epoch, ordered app/helper pins, local nonce, then base64 DER.
static NSString *ticket(FILE *input, FILE *output) {
    unsigned char random[32];
    if (SecRandomCopyBytes(kSecRandomDefault, sizeof random, random)) exit(10);
    NSString *nonce = hex(random, sizeof random);
    fprintf(output, "%s\n", nonce.UTF8String);
    fflush(output);
    char line[320];
    if (!fgets(line, sizeof line, input)) exit(11);
    size_t length = strcspn(line, "\n");
    if (line[length] != '\n' || length <= 165) exit(11);
    line[length] = 0;
    NSString *s = [NSString stringWithCString:line encoding:NSASCIIStringEncoding];
    if (![s hasPrefix:@"lab1/"]) exit(11);
    NSString *message = [s substringToIndex:165];
    NSData *sig = decode([s substringFromIndex:165]);
    NSDictionary *attrs = @{(__bridge id)kSecAttrKeyType: (__bridge id)kSecAttrKeyTypeECSECPrimeRandom,
                            (__bridge id)kSecAttrKeyClass: (__bridge id)kSecAttrKeyClassPublic};
    SecKeyRef key = SecKeyCreateWithData((__bridge CFDataRef)decode(ANCHOR), (__bridge CFDictionaryRef)attrs, NULL);
    if (!key || !sig || !SecKeyVerifySignature(key, kSecKeyAlgorithmECDSASignatureMessageX962SHA256,
            (__bridge CFDataRef)[message dataUsingEncoding:NSASCIIStringEncoding], (__bridge CFDataRef)sig, NULL)) exit(12);
    CFRelease(key);
    if (![[message substringFromIndex:101] isEqual:nonce]) exit(13);
    return message;
}

static BOOL matches(SecCodeRef code, NSString *pin) {
    NSString *rule = [NSString stringWithFormat:@"cdhash H\"%@\"", pin];
    SecRequirementRef req;
    if (SecRequirementCreateWithString((__bridge CFStringRef)rule, 0, &req)) exit(14);
    OSStatus status = SecCodeCheckValidity(code, kSecCSStrictValidate, req);
    CFRelease(req);
    return status == errSecSuccess;
}

static void check(int fd, NSString *message, FILE *input, FILE *output) {
    audit_token_t token;
    socklen_t size = sizeof(token);
    uid_t uid;
    gid_t gid;
    if (getpeereid(fd, &uid, &gid) || uid != geteuid() ||
        getsockopt(fd, SOL_LOCAL, LOCAL_PEERTOKEN, &token, &size) || size != sizeof(token)) exit(15);
    NSDictionary *attrs = @{(__bridge id)kSecGuestAttributeAudit: [NSData dataWithBytes:&token length:size]};
    SecCodeRef self, peer;
    if (SecCodeCopySelf(0, &self) ||
        SecCodeCopyGuestWithAttributes(NULL, (__bridge CFDictionaryRef)attrs, 0, &peer)) exit(16);
    BOOL own = matches(self, [message substringWithRange:NSMakeRange(APP ? 21 : 61, 40)]);
    BOOL other = matches(peer, [message substringWithRange:NSMakeRange(APP ? 61 : 21, 40)]);
    CFRelease(self);
    CFRelease(peer);
    fprintf(output, "build=%d self=%d peer=%d\n", BUILD, own, other);
    // Keep both guests alive until both dynamic checks finish.
    fflush(output);
    if (fgetc(input) != 'G' || !own || !other) exit(17);
}

static void attest(int fd, FILE *input, FILE *output) {
    NSString *message = ticket(input, output);
    check(fd, message, input, output);
    // Agree on the same epoch and pair before any simulated read.
    char prefix[101];
    if (write(fd, message.UTF8String, sizeof prefix) != sizeof prefix ||
        recv(fd, prefix, sizeof prefix, MSG_WAITALL) != sizeof prefix ||
        memcmp(prefix, message.UTF8String, sizeof prefix)) exit(24);
}
