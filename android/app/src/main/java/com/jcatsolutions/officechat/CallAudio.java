package com.jcatsolutions.officechat;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.PowerManager;

import java.util.List;

/**
 * Where call sound plays, as in WhatsApp: voice calls on the earpiece (screen goes dark against the ear),
 * video calls and the Speaker button on the loudspeaker, and a connected headset always wins.
 * The WebView's own WebRTC picks the loudspeaker for everything, which is loud and harder to cancel echo on.
 */
final class CallAudio {

    private static PowerManager.WakeLock proximity;

    private CallAudio() {}

    /** Called from the call screen (Speaker button, and once the call connects). */
    static synchronized void setSpeaker(Context c, boolean speaker) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        try {
            am.setMode(AudioManager.MODE_IN_COMMUNICATION);
            boolean headset;
            if (Build.VERSION.SDK_INT >= 31) {
                AudioDeviceInfo target = pick(am.getAvailableCommunicationDevices(), speaker);
                headset = target != null && isHeadset(target.getType());
                if (target != null) am.setCommunicationDevice(target);
            } else {
                headset = hasHeadset(am);
                am.setSpeakerphoneOn(speaker && !headset);
            }
            // Against the ear: dark screen so the cheek can't press buttons.
            setProximity(c, !speaker && !headset);
        } catch (Exception ignored) {
            // Some phones refuse; the call keeps the WebView's choice.
        }
    }

    /** Call over: hand the audio back to normal. */
    static synchronized void reset(Context c) {
        setProximity(c, false);
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice();
            else am.setSpeakerphoneOn(false);
            am.setMode(AudioManager.MODE_NORMAL);
        } catch (Exception ignored) {
        }
    }

    private static AudioDeviceInfo pick(List<AudioDeviceInfo> devices, boolean speaker) {
        AudioDeviceInfo found = null;
        int best = Integer.MAX_VALUE;
        for (AudioDeviceInfo d : devices) {
            int rank = rank(d.getType(), speaker);
            if (rank < best) { best = rank; found = d; }
        }
        return found;
    }

    /** Lower is better. A headset beats both the speaker and the earpiece. */
    private static int rank(int type, boolean speaker) {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == 26 /* TYPE_BLE_HEADSET */) return 0;
        if (type == AudioDeviceInfo.TYPE_WIRED_HEADSET || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                || type == AudioDeviceInfo.TYPE_USB_HEADSET) return 1;
        if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return speaker ? 2 : 4;
        if (type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) return speaker ? 4 : 2;
        return 9;
    }

    private static boolean isHeadset(int type) {
        return rank(type, false) <= 1;
    }

    private static boolean hasHeadset(AudioManager am) {
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (isHeadset(d.getType())) return true;
        }
        return false;
    }

    private static void setProximity(Context c, boolean on) {
        try {
            if (on) {
                if (proximity == null) {
                    PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
                    if (pm == null || !pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return;
                    proximity = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "jcat:call-proximity");
                    proximity.setReferenceCounted(false);
                }
                if (!proximity.isHeld()) proximity.acquire(4 * 60 * 60 * 1000L);
            } else if (proximity != null && proximity.isHeld()) {
                proximity.release();
            }
        } catch (Exception ignored) {
        }
    }
}
