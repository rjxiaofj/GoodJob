// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.boss;

import com.goodjob.application.controller.BossConfigController;
import com.goodjob.application.entity.BlacklistEntity;
import com.goodjob.application.service.BossResumeImageService;
import com.goodjob.application.service.BossService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BossConfigControllerBlacklistTest {

    @Test
    void addBlacklistDefaultsTypeToCompanyAndTrimsValue() {
        BossService service = mock(BossService.class);
        BossResumeImageService imageService = mock(BossResumeImageService.class);
        when(service.addBlacklist("company", "紫讯")).thenReturn(true);
        BossConfigController controller = new BossConfigController(service, imageService);

        BlacklistEntity request = new BlacklistEntity();
        request.setValue("  紫讯  ");
        BlacklistEntity result = controller.addBlacklist(request);

        verify(service).addBlacklist("company", "紫讯");
        assertEquals("company", result.getType());
        assertEquals("紫讯", result.getValue());
    }

    @Test
    void addBlacklistRejectsBlankValue() {
        BossService service = mock(BossService.class);
        BossResumeImageService imageService = mock(BossResumeImageService.class);
        BossConfigController controller = new BossConfigController(service, imageService);

        BlacklistEntity request = new BlacklistEntity();
        request.setType("company");
        request.setValue("   ");
        controller.addBlacklist(request);

        verify(service, never()).addBlacklist(anyString(), anyString());
    }

    @Test
    void addBlacklistKeepsExplicitType() {
        BossService service = mock(BossService.class);
        BossResumeImageService imageService = mock(BossResumeImageService.class);
        when(service.addBlacklist("recruiter", "王小明")).thenReturn(true);
        BossConfigController controller = new BossConfigController(service, imageService);

        BlacklistEntity request = new BlacklistEntity();
        request.setType("recruiter");
        request.setValue(" 王小明 ");
        controller.addBlacklist(request);

        verify(service).addBlacklist("recruiter", "王小明");
    }
}
