package com.faisal.outreach.core;

/** Delivery outcome of an application. PENDING means saved but never attempted. */
public enum OutreachStatus {
    PENDING,
    SENT,
    FAILED,
    DRY_RUN
}
