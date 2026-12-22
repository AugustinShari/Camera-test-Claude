// Pose sur une connexion les mêmes réglages que l'app sur Android (Tls.watch) : le banc n'a pas les classes d'Android.
#include <jni.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <sys/socket.h>

JNIEXPORT jint JNICALL Java_org_temoin_BancTelephone_veille(JNIEnv *env, jclass c, jint fd, jint ms) {
    int idle = ms / 2000 < 2 ? 2 : ms / 2000, two = 2, three = 3;
    int r = setsockopt(fd, IPPROTO_TCP, TCP_USER_TIMEOUT, &ms, sizeof ms);
    r |= setsockopt(fd, IPPROTO_TCP, TCP_KEEPIDLE, &idle, sizeof idle);
    r |= setsockopt(fd, IPPROTO_TCP, TCP_KEEPINTVL, &two, sizeof two);
    r |= setsockopt(fd, IPPROTO_TCP, TCP_KEEPCNT, &three, sizeof three);
    return r;
}
