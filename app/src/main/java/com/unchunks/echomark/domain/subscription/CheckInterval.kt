package com.unchunks.echomark.domain.subscription

import java.util.concurrent.TimeUnit

/**
 * 購読の確認の頻度。毎晩はほかの夜間の仕事と一緒に確認し、それより頻繁なものは1時間ごとの定期の仕事で、期限が来たものだけ確認する。
 * @property intervalMillis 確認の間隔。毎晩は null(夜間の仕事に任せる)
 */
enum class CheckInterval(val label: String, val intervalMillis: Long?) {
    NIGHTLY("毎晩", null),
    EVERY_6_HOURS("6時間ごと", TimeUnit.HOURS.toMillis(6)),
    HOURLY("1時間ごと", TimeUnit.HOURS.toMillis(1));

    companion object {
        /** DB の値から読む。読めなければ毎晩 */
        fun of(name: String?): CheckInterval = entries.firstOrNull { it.name == name } ?: NIGHTLY

        /**
         * 定期の仕事がずれて少し早く動いても確認するための余裕(1時間ごとの仕事が 59 分で動いたとき、次の回まで待たせない)
         */
        val TOLERANCE_MILLIS: Long = TimeUnit.MINUTES.toMillis(10)
    }
}
