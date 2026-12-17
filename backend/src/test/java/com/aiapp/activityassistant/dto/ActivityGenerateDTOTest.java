package com.aiapp.activityassistant.dto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：AI 生成项开关与任意勾选判断。
 */
class ActivityGenerateDTOTest {

    @Test
    @DisplayName("五个生成项默认关闭，且每一项都能独立打开")
    void eachOptionCanBeSelectedIndependently() {
        assertFalse(new ActivityGenerateDTO().anySelected());

        ActivityGenerateDTO tasks = new ActivityGenerateDTO();
        tasks.setTasks(true);
        assertTrue(tasks.anySelected());
        assertTrue(tasks.wantTasks());
        assertFalse(tasks.wantMaterials());

        ActivityGenerateDTO materials = new ActivityGenerateDTO();
        materials.setMaterials(true);
        assertTrue(materials.anySelected());
        assertTrue(materials.wantMaterials());

        ActivityGenerateDTO questionnaire = new ActivityGenerateDTO();
        questionnaire.setQuestionnaire(true);
        assertTrue(questionnaire.anySelected());
        assertTrue(questionnaire.wantQuestionnaire());

        ActivityGenerateDTO reminders = new ActivityGenerateDTO();
        reminders.setReminders(true);
        assertTrue(reminders.anySelected());
        assertTrue(reminders.wantReminders());

        ActivityGenerateDTO introduction = new ActivityGenerateDTO();
        introduction.setIntroduction(true);
        assertTrue(introduction.anySelected());
        assertTrue(introduction.wantIntroduction());
    }

    @Test
    @DisplayName("显式关闭所有开关时任一勾选判断为 false")
    void explicitlyDisabledOptionsAreNotSelected() {
        ActivityGenerateDTO dto = new ActivityGenerateDTO();
        dto.setTasks(false);
        dto.setMaterials(false);
        dto.setQuestionnaire(false);
        dto.setReminders(false);
        dto.setIntroduction(false);

        assertFalse(dto.anySelected());
        assertFalse(dto.wantTasks());
        assertFalse(dto.wantMaterials());
        assertFalse(dto.wantQuestionnaire());
        assertFalse(dto.wantReminders());
        assertFalse(dto.wantIntroduction());
    }
}
