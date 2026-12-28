package com.manello.piano;

import android.media.midi.MidiDeviceService;
import android.media.midi.MidiDeviceStatus;
import android.media.midi.MidiReceiver;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.IOException;

/**
 * Holds a C major chord with both hands as soon as somebody listens. This is Java because it runs
 * in a process of its own, where the Kotlin library of the app is missing.
 */
public class TestPiano extends MidiDeviceService {
    @Override
    public MidiReceiver[] onGetInputPortReceivers() {
        return new MidiReceiver[0];
    }

    @Override
    public void onDeviceStatusChanged(MidiDeviceStatus status) {
        if (status.getOutputPortOpenCount(0) == 0) return;
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            byte on = (byte) 0x90;
            byte[] keys = {on, 48, 90, on, 64, 90, on, 67, 90, on, 72, 90};
            try {
                getOutputPortReceivers()[0].send(keys, 0, keys.length);
            } catch (IOException e) {
                Log.w("Manello", "The test piano could not play", e);
            }
        }, 1_500);
    }
}
