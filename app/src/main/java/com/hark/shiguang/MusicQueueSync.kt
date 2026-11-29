package com.hark.shiguang

/**
 * 1.7.49（审计 P2-2）：MusicState.sync() 以前每个播放器事件（进度、缓冲、播放 / 暂停…）都把整份播放队列
 * getMediaItemAt 重建一遍：几千首的队列在主线程频繁 O(n)。现在只有队列真的可能变了才重建。
 */
object MusicQueueSync {
    /** [timelineChanged] = 这批事件里有 EVENT_TIMELINE_CHANGED（加歌、删歌、换队列、拖动）；[first] = 刚连上播放服务。 */
    fun needsRebuild(first: Boolean, timelineChanged: Boolean, have: Int, count: Int): Boolean = first || timelineChanged || have != count
}
