package com.activityassistant.entity;

import java.time.LocalDateTime;

public record InterestWindow(String accountId, String category, LocalDateTime windowStart, long views,
                             long dwellMs, long shareClicks, long score) {}
