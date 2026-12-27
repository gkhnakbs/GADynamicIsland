package com.gkhnakbs.gadynamicisland.benchmark

/**
 * Marks benchmark methods that measure Phase 1-only trace sections (e.g. TabularDigitsCanvas.draw)
 * so the pre-Phase-1 worktree run can execute only the 5 identical core scenarios.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class Phase1TraceOnly
