package com.ddalkkak.eq.shell;

/** Shizuku 도우미 (셸 UID). 소리는 파이프로만, 바인더는 제어만 */
interface IShellCapture {
    /** Shizuku 가 서비스를 없앨 때 부름 (번호 고정) */
    void destroy() = 16777114;
    /** 정책 등록 + 녹음 시작. 48 kHz 스테레오 16비트 PCM 이 흐르는 파이프의 읽는 쪽을 돌려줌. excludeUids: 안 가져올 앱 (우리 앱 포함) */
    ParcelFileDescriptor start(in int[] excludeUids) = 1;
    void stop() = 2;
}
