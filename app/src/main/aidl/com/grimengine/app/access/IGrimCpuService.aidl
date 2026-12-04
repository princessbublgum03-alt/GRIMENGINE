package com.grimengine.app.access;

interface IGrimCpuService {
    void destroy() = 16777114;
    String readProcStat() = 1;
    int getProcessUid() = 2;
    String inspectAngle(String packageName) = 7;
    String setAngleDriver(String packageName, String driver) = 8;
}
