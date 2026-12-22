//File: src/main/java/com/qinggan/audiorecord/record/NativeRecord.java
package com.qinggan.audiorecord.record;

import android.util.Log;
import com.qinggan.audiorecord.record.api.IRecord;
import com.qinggan.audiorecord.record.api.IRecordListener;

public class NativeRecord extends IRecord {

    private static final String TAG = "NativeRecord";

    private static native int registerRecordListener(IRecordListener listener);
    // setChannelNum в libSpeechRecord4Mic.so НЕ зарегистрирован (RegisterNatives только для register/unRegister/start/stop),
    // вызов приводит к UnsatisfiedLinkError. Библиотека всегда отдаёт 6 каналов: 4 микрофона + 2 опорных.
    private static native int startAudioRecord();
    private static native int stopAudioRecord();
    private static native int unRegisterRecordListener(IRecordListener listener);

    // ===== Singleton =====
    private static volatile NativeRecord instance;

    private NativeRecord() {
        // Private constructor for singleton
    }

    public static NativeRecord getInstance() {
        if (instance == null) {
            synchronized (NativeRecord.class) {
                if (instance == null) {
                    instance = new NativeRecord();
                }
            }
        }
        return instance;
    }

    // ===== Library loading =====
    static {
        try {
            System.loadLibrary("SpeechRecord4Mic");
            Log.i(TAG, "libSpeechRecord4Mic.so loaded successfully");
        } catch (UnsatisfiedLinkError e) {
            Log.e(TAG, "Failed to load libSpeechRecord4Mic.so: " + e.getMessage(), e);
            throw e;
        }
    }

    // ===== Implementation of IRecord abstract methods =====

    @Override
    public int getChannelNumb() {
        return 6; // default: 4 mic + 2 reference for AEC
    }

    @Override
    public void setChannelNumb(int i) {
        // Не поддерживается библиотекой (см. комментарий к native-методам)
        Log.d(TAG, "setChannelNumb(" + i + ") ignored, library always records 6 channels");
    }

    // Как в штатном QGSpeechService: native-регистрация слушателя — в момент добавления,
    // onStart/onStop вызываются из Java (библиотека их не вызывает)
    @Override
    public void addRecordListener(IRecordListener listener) {
        if (getRecordListeners().contains(listener)) return;
        super.addRecordListener(listener);
        int result = registerRecordListener(listener);
        Log.d(TAG, "registerRecordListener() = " + result);
    }

    @Override
    public void removeRecordListener(IRecordListener listener) {
        if (!getRecordListeners().contains(listener)) return;
        super.removeRecordListener(listener);
        int result = unRegisterRecordListener(listener);
        Log.d(TAG, "unRegisterRecordListener() = " + result);
    }

    @Override
    public void startRecord() {
        for (IRecordListener listener : new java.util.ArrayList<>(getRecordListeners())) {
            listener.onStart();
        }
        int startResult = startAudioRecord();
        Log.d(TAG, "startAudioRecord() = " + startResult);
    }

    @Override
    public void stopRecord() {
        int result = stopAudioRecord();
        Log.d(TAG, "stopAudioRecord() = " + result);
        for (IRecordListener listener : new java.util.ArrayList<>(getRecordListeners())) {
            listener.onStop();
        }
    }

    @Override
    public void release() {
        for (IRecordListener listener : new java.util.ArrayList<>(getRecordListeners())) {
            removeRecordListener(listener);
        }
        Log.d(TAG, "release() done");
    }

    // ===== Helper methods =====

    public boolean initialize(int channels) {
        return true;
    }

    public boolean initialize() {
        return initialize(6);
    }

    public boolean startWithListener(IRecordListener listener) {
        try {
            addRecordListener(listener);
            startRecord();
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Failed to start with listener", e);
            return false;
        }
    }
}