package com.soothingtech.glean.task.extract;

/** 证据区间越界：对应错误码 E2002（5.7.3.4 第 371 行） */
public class EvidenceOutOfRangeException extends IllegalStateException {

    public EvidenceOutOfRangeException(String message) {
        super(message);
    }
}
