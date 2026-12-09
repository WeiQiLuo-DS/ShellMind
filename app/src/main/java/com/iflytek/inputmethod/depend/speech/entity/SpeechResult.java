package com.iflytek.inputmethod.depend.speech.entity;

import android.os.Parcel;
import android.os.Parcelable;

public class SpeechResult implements Parcelable {
    private String mResult;
    private boolean mIsLast;

    public SpeechResult() {
    }

    protected SpeechResult(Parcel in) {
        this.mResult = in.readString();
        this.mIsLast = (in.readInt() == 1);
    }

    public String getResult() {
        return mResult != null ? mResult : "";
    }

    public boolean isLast() {
        return mIsLast;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(mResult);
        dest.writeInt(mIsLast ? 1 : 0);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<SpeechResult> CREATOR = new Creator<SpeechResult>() {
        @Override
        public SpeechResult createFromParcel(Parcel in) {
            return new SpeechResult(in);
        }

        @Override
        public SpeechResult[] newArray(int size) {
            return new SpeechResult[size];
        }
    };
}
