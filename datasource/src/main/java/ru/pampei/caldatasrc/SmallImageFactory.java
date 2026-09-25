package ru.pampei.caldatasrc;

import android.graphics.drawable.Icon;

import androidx.wear.watchface.complications.data.SmallImage;
import androidx.wear.watchface.complications.data.SmallImageType;

final class SmallImageFactory {
    private SmallImageFactory() {}

    static SmallImage create(Icon icon) {
        return new SmallImage(icon, SmallImageType.PHOTO, null);
    }
}
