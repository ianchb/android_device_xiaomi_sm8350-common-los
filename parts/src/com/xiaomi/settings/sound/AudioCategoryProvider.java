// SPDX-License-Identifier: Apache-2.0

package com.xiaomi.settings.sound;

import com.android.settingslib.drawer.EntriesProvider;
import com.android.settingslib.drawer.EntryController;
import com.xiaomi.settings.R;

import java.util.List;

public final class AudioCategoryProvider extends EntriesProvider {
    @Override
    protected List<EntryController> createEntryControllers() {
        return List.of(new EntryController() {
            @Override
            public String getKey() {
                return "xiaomi_audio_category";
            }

            @Override
            protected MetaData getMetaData() {
                return new MetaData("com.android.settings.category.ia.sound")
                        .setTitle(R.string.xiaomi_audio_category)
                        .setOrder(-200);
            }
        });
    }
}
