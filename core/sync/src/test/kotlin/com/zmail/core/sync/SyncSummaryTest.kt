package com.zmail.core.sync

import org.junit.Assert.*
import org.junit.Test

class SyncSummaryTest {
    @Test fun allFailedIsNeverDescribedAsSynced() {
        val result = BatchSyncProgress(44, 44, 0, 44).summary("分组邮箱")
        assertTrue("失败" in result && "44" in result)
        assertFalse("已同步" in result)
    }

    @Test fun handlesEmptyPartialAndSuccessfulResults() {
        assertTrue("没有可同步" in BatchSyncProgress(0, 0, 0, 0).summary("主要邮箱"))
        val partial = BatchSyncProgress(50, 50, 47, 3, newMessages = 12).summary("活跃邮箱")
        assertTrue("47/50" in partial && "失败 3" in partial && "新增 12" in partial)
        assertTrue("暂无新邮件" in BatchSyncProgress(2, 2, 2, 0).summary("分组邮箱"))
    }
}
