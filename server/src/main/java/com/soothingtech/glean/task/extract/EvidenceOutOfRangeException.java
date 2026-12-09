package com.soothingtech.glean.task.extract;

import com.soothingtech.glean.common.ErrorCodes;

/**
 * 证据区间越界，对应错误码 {@link ErrorCodes#TASK_EXTRACTION_INVALID E2002}（5.7.3.4 第 371 行）。
 *
 * <p>评审非阻塞 5 指出 E2002 此前是死码（注释写"#30 起使用"却从不抛）。
 * 现在本异常携带该错误码，调用方可直接映射成 E2002。
 */
public class EvidenceOutOfRangeException extends IllegalStateException {

    private final String code = ErrorCodes.TASK_EXTRACTION_INVALID;

    public EvidenceOutOfRangeException(String message) {
        super(message);
    }

    /** 对外错误码，恒为 E2002 */
    public String getCode() {
        return code;
    }
}