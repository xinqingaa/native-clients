# 保留文件名属性和行号，供对应 Release 的 mapping.txt 还原堆栈位置。
-keepattributes SourceFile,LineNumberTable
# 将产物中的源码文件名统一为 SourceFile，原始位置信息由 mapping.txt 提供。
-renamesourcefileattribute SourceFile

# AGP 9.0.1 的默认优化规则已覆盖这些枚举方法。这里显式记录海港按名称读写的枚举边界。

# DataStore 通过 name 写入主题和涨跌色设置，再用 entries 按名称读取。
-keepclassmembers enum dev.nativeclients.harbor.core.model.ThemeMode,
                       dev.nativeclients.harbor.core.model.PriceColorScheme {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# 交易协议按名称解析方向和订单状态，交易草稿与预览也按名称恢复方向。
-keepclassmembers enum dev.nativeclients.harbor.core.model.OrderSide,
                       dev.nativeclients.harbor.core.model.OrderStatus {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# 社区 SavedStateHandle 用枚举名称恢复页签和筛选条件。
-keepclassmembers enum dev.nativeclients.harbor.feature.community.CommunityTab,
                       dev.nativeclients.harbor.core.model.CommunityFilter {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Bundle 状态和 Fragment 参数用枚举名称恢复主页页签、图表周期与指标、自选筛选与排序。
-keepclassmembers enum dev.nativeclients.harbor.ui.HarborTab,
                       dev.nativeclients.harbor.core.model.ChartPeriod,
                       dev.nativeclients.harbor.core.model.ChartOverlay,
                       dev.nativeclients.harbor.core.model.ChartSubIndicator,
                       dev.nativeclients.harbor.feature.market.WatchlistFragment$Filter,
                       dev.nativeclients.harbor.feature.market.WatchlistFragment$Sort {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
