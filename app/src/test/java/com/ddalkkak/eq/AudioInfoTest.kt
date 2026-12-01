package com.ddalkkak.eq

import com.ddalkkak.eq.engine.AudioInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 갤럭시 S23(안드로이드 16) 의 실제 dumpsys 줄로 만든 기준 */
class AudioInfoTest {
    private val flinger = """
Output thread 0xb4000074234af140, name AudioOut_15, tid 3438, type 0 (MIXER):
  I/O handle: 21
  Sample rate: 48000 Hz
  HAL format: 0x4 (AUDIO_FORMAT_PCM_8_24_BIT)
  Processing format: 0x4 (AUDIO_FORMAT_PCM_8_24_BIT)
  Output devices: 0x80 (AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)
  3 Tracks of which 0 are active
    Type     Id Active Client(pid/uid) Session Port Id S  Flags   Format Chn mask  SRate ST Usg CT  G db  L dB  R dB  VS dB  PortVol dB  PortMuted   Server FrmCnt  FrmRdy F Underruns  Flushed BitPerfect InternalMute    L Vol    R Vol Drain State CType   Latency
           1302     no   23483/  10562   10641    2311 P  0x400 00000001 00000003  48000  3   1  2  -inf  -6.2  -6.2     0          -29      false 002D6540  19200   19200 A         0        0      false        false 0.488068 0.488068     Y     8     0  475.80 k
           1274     no    7581/  10494   10985    2267 P  0x600 00000005 00000003  44100  3   1  0  -inf     0     0     0          -29      false 01A696D0   4420    1824 A         0        0      false        false 1.000000 1.000000     Y     8     0  110.60 k
  Local log:
   12-01 00:30:24.534 removeTrack_l (0xb400007415459f80)        1252     no   26831/  10227   10745    2235 T  0x600 00000005 00000003  44100  3   1  2     0     0     0     0          -31      false 0070C0D4   4420    1774 f         0        0      false        false 1.000000 1.000000     Y     2     0  114.60 k
Output thread 0xb4000074115bb00, name AudioOut_D, tid 3287, type 0 (MIXER):
  Sample rate: 48000 Hz
  HAL format: 0x1 (AUDIO_FORMAT_PCM_16_BIT)
  Output devices: 0x2 (AUDIO_DEVICE_OUT_SPEAKER)
    Type     Id Active Client(pid/uid) Session Port Id S  Flags   Format Chn mask  SRate ST Usg CT  G db  L dB  R dB  VS dB  PortVol dB  PortMuted   Server FrmCnt  FrmRdy F Underruns  Flushed BitPerfect InternalMute    L Vol    R Vol Drain State CType   Latency
       S    854     no    2277/   1000    6689    1549 S  0x600 00000001 00000001  48000  2   6  0   -17     0     0     0          -17      false 000189C0  33600       0 f         0        0      false        false 1.000000 1.000000     Y     2     0   46.37 k
""".trimIndent()

    @Test fun flinger() {
        val m = AudioInfo.parseFlinger(flinger)
        val yt = m.getValue(10641)
        assertEquals(1, yt.first)                       // 16비트
        assertEquals(48000 to 2, yt.second)
        assertEquals("AudioOut_15", yt.third!!.name)
        assertEquals("24비트", yt.third!!.halFormat)
        assertEquals("블루투스", yt.third!!.device)
        val hiby = m.getValue(10985)
        assertEquals("32비트 float", AudioInfo.formatName(hiby.first))
        assertEquals(44100, hiby.second.first)
        assertNull("로그에 남은 지난 트랙은 안 셈", m[10745])
        assertEquals("폰 스피커", m.getValue(6689).third!!.device)
        assertEquals(1, m.getValue(6689).second.second)
    }

    @Test fun bluetooth() {
        // AOSP A2dpStateMachine 덤프 형식 (기기마다 조금씩 다를 수 있음)
        val ldac = "  mCodecStatus: {mCodecConfig:{codecName:LDAC,mCodecType:4,mCodecPriority:1000001,mSampleRate:0x8(96000)," +
            "mBitsPerSample:0x2(24),mChannelMode:0x2(STEREO),mCodecSpecific1:1000,mCodecSpecific2:0}, mCodecsLocalCapabilities:..."
        assertEquals(AudioInfo.Codec("LDAC", "96kHz", "24비트", "990kbps (음질 우선)"), AudioInfo.parseBluetooth(ldac))
        val aac = "mCodecConfig: {mCodecType:1,mSampleRate:0x1(44100),mBitsPerSample:0x1(16),mCodecSpecific1:0}"
        assertEquals(AudioInfo.Codec("AAC", "44.1kHz", "16비트", ""), AudioInfo.parseBluetooth(aac))
        assertNull(AudioInfo.parseBluetooth("A2DP: no active device"))
    }

    @Test fun playback() {
        val audio = """
  AudioPlaybackConfiguration piid:71 deviceIds:[] type:android.media.SoundPool u/pid:1000/2277 state:idle attr:AudioAttributes: usage=USAGE_VOICE_COMMUNICATION content=CONTENT_TYPE_SPEECH flags=0x800(FLAG_MUTE_HAPTIC)  tags=stv_call_connection bundle=null sessionId:0 mutedState:none  FormatInfo{isSpatialized=false, channelMask=0x0, sampleRate=0}
  AudioPlaybackConfiguration piid:10471 deviceIds:[3] type:android.media.AudioTrack u/pid:10562/23483 state:paused attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_MUSIC flags=0xA00(FLAG_DEEP_BUFFER+FLAG_MUTE_HAPTIC)  tags= bundle=null sessionId:10641 mutedState:none  FormatInfo{isSpatialized=false, channelMask=0x3, sampleRate=48000}
  AudioPlaybackConfiguration piid:10607 deviceIds:[3] type:AAudio u/pid:10227/26831 state:started attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_UNKNOWN source=DEFAULT flags=0x0 tags= bundle=null sessionId:10873 mutedState:none  FormatInfo{isSpatialized=false, channelMask=0x3, sampleRate=44100}
  AudioPlaybackConfiguration piid:6871 deviceIds:[3] type:android.media.MediaPlayer u/pid:10045/4163 state:stopped attr:AudioAttributes: usage=USAGE_VOICE_COMMUNICATION content=CONTENT_TYPE_SONIFICATION flags=0x800(FLAG_MUTE_HAPTIC)  tags= bundle=null sessionId:7217 mutedState:none  FormatInfo{isSpatialized=false, channelMask=0x1, sampleRate=48000}
""".trimIndent()
        assertEquals(listOf(Triple(10562, "paused", 10641), Triple(10227, "started", 10873)), AudioInfo.parsePlayback(audio))
    }
}
