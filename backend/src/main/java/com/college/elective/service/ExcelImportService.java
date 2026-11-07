package com.college.elective.service;

import com.college.elective.common.ExcelModule;
import com.college.elective.vo.ImportResultVO;
import org.springframework.web.multipart.MultipartFile;

/**
 * Excel 批量导入：模板生成与数据导入。
 */
public interface ExcelImportService {

    /** 生成导入模板（含「导入数据」「填写说明」两个 sheet） */
    byte[] buildTemplate(ExcelModule module);

    /** 解析并逐行入库，返回成功/失败明细 */
    ImportResultVO importData(ExcelModule module, MultipartFile file);
}
