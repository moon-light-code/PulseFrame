/*
 * SPDX-FileCopyrightText: 2025 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.gamebar;

interface IShizukuTelemetryService {
    void destroy() = 16777114;

    int getUid() = 1;
    String getForegroundPackage() = 2;
    int getFocusedTaskId() = 3;
    float getSurfaceFlingerFps(String targetPackage) = 4;
    String readTextFile(String path) = 5;
    String[] listDirectory(String path) = 6;
    float getCpuUsagePercent() = 7;
    String readThermalServiceTemp(int thermalType) = 8;
}
