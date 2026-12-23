/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.content.pm.ServiceInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelKeepAliveServiceTest {
    @Test
    fun onlyAndroid14AndLaterUseTheSpecialUseType() {
        for (sdk in 23..33) assertEquals(0, ModelKeepAliveService.foregroundType(sdk))
        for (sdk in 34..36) {
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, ModelKeepAliveService.foregroundType(sdk))
        }
    }
}
