package com.smartscript.platform.review.mapper;

import com.smartscript.platform.review.domain.OperationLog;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 操作日志Mapper
 *
 * @author smartscript
 */
@Mapper
public interface OperationLogMapper {

    /** 新增操作日志 */
    int insertOperationLog(OperationLog operationLog);

    /** 条件查询操作日志列表 */
    List<OperationLog> selectOperationLogList(OperationLog operationLog);
}
