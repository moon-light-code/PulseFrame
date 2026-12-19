/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.gamebar;

interface IShizukuTelemetryService {
    void destroy() = 16777114;

    int getUid();
    String getForegroundPackage();
    int getFocusedTaskId();
    float getSurfaceFlingerFps(String targetPackage);
    String readTextFile(String path);
    String[] listDirectory(String path);
    float getCpuUsagePercent();
    String readThermalServiceTemp(int thermalType);
}
