package com.grimengine.app.access;

interface IGrimCpuService {
    void destroy() = 16777114;
    String readProcStat() = 1;
    String readCpuTopology() = 3;
    int getProcessUid() = 2;
}
