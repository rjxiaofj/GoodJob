// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.boss;

import com.goodjob.application.entity.BlacklistEntity;
import com.goodjob.application.entity.BossConfigEntity;
import com.goodjob.application.entity.BossOptionEntity;
import com.goodjob.application.mapper.BlacklistMapper;
import com.goodjob.application.mapper.BossConfigMapper;
import com.goodjob.application.mapper.BossIndustryMapper;
import com.goodjob.application.mapper.BossJobDataMapper;
import com.goodjob.application.mapper.BossOptionMapper;
import com.goodjob.application.service.BossService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class BossServiceBlacklistTest {

    private final BossOptionMapper optionMapper = mock(BossOptionMapper.class);
    private final BossIndustryMapper industryMapper = mock(BossIndustryMapper.class);
    private final BossConfigMapper configMapper = mock(BossConfigMapper.class);
    private final BlacklistMapper blacklistMapper = mock(BlacklistMapper.class);
    private final BossJobDataMapper jobDataMapper = mock(BossJobDataMapper.class);
    private final DataSource dataSource = mock(DataSource.class);
    private final BossService service = new BossService(
            optionMapper, industryMapper, configMapper, blacklistMapper, jobDataMapper, dataSource);

    private static BlacklistEntity blacklist(String type, String value) {
        BlacklistEntity e = new BlacklistEntity();
        e.setType(type);
        e.setValue(value);
        return e;
    }

    private static BossOptionEntity option(String type, String name, String code) {
        BossOptionEntity o = new BossOptionEntity();
        o.setType(type);
        o.setName(name);
        o.setCode(code);
        return o;
    }

    @Test
    void getBlackCompaniesSupportsLegacyBossTypeAndTrims() {
        when(blacklistMapper.selectList(any())).thenReturn(Arrays.asList(
                blacklist("company", " 法本信息 "),
                blacklist("boss", "福州英合云"),
                blacklist("company", "   "),
                blacklist("company", null)
        ));

        Set<String> companies = service.getBlackCompanies();
        assertEquals(Set.of("法本信息", "福州英合云"), companies);

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<BlacklistEntity>> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper.class);
        verify(blacklistMapper).selectList(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        String params = captor.getValue().getParamNameValuePairs().toString();
        assertTrue(sql.toUpperCase().contains("IN"));
        assertTrue(params.contains("company"));
        assertTrue(params.contains("boss"));
    }

    @Test
    void addBlacklistTrimsValueAndRejectsBlank() {
        when(blacklistMapper.selectCount(any())).thenReturn(0L);
        when(blacklistMapper.insert(any(BlacklistEntity.class))).thenReturn(1);

        assertTrue(service.addBlacklist("company", "  紫讯  "));
        ArgumentCaptor<BlacklistEntity> captor = ArgumentCaptor.forClass(BlacklistEntity.class);
        verify(blacklistMapper).insert(captor.capture());
        assertEquals("company", captor.getValue().getType());
        assertEquals("紫讯", captor.getValue().getValue());

        assertFalse(service.addBlacklist("company", "   "));
        assertFalse(service.addBlacklist("company", null));
        assertFalse(service.addBlacklist("company", ""));
        verify(blacklistMapper, times(1)).insert(any(BlacklistEntity.class));
    }

    @Test
    void addBlacklistDefaultsTypeToCompanyWhenMissing() {
        when(blacklistMapper.selectCount(any())).thenReturn(0L);
        when(blacklistMapper.insert(any(BlacklistEntity.class))).thenReturn(1);

        assertTrue(service.addBlacklist(null, "某公司"));
        ArgumentCaptor<BlacklistEntity> captor = ArgumentCaptor.forClass(BlacklistEntity.class);
        verify(blacklistMapper).insert(captor.capture());
        assertEquals("company", captor.getValue().getType());
    }

    @Test
    void loadBossConfigConvertsSalaryAndExperienceNamesToCodes() {
        BossConfigEntity entity = new BossConfigEntity();
        entity.setKeywords("[\"Java\"]");
        entity.setSalary("[20-50K,5-10K,不限]");
        entity.setExperience("[3-5年,1-3年,不限]");

        when(configMapper.selectOne(any())).thenReturn(entity);
        when(optionMapper.selectOne(any())).thenAnswer(inv -> {
            Object arg = inv.getArgument(0);
            Collection<Object> params = ((com.baomidou.mybatisplus.core.conditions.AbstractWrapper<?, ?, ?>) arg)
                    .getParamNameValuePairs().values();
            if (params.contains("salary") && params.contains("20-50K")) return option("salary", "20-50K", "406");
            if (params.contains("salary") && params.contains("5-10K")) return option("salary", "5-10K", "404");
            if (params.contains("salary") && params.contains("不限")) return option("salary", "不限", "0");
            if (params.contains("experience") && params.contains("3-5年")) return option("experience", "3-5年", "105");
            if (params.contains("experience") && params.contains("1-3年")) return option("experience", "1-3年", "104");
            if (params.contains("experience") && params.contains("不限")) return option("experience", "不限", "0");
            return null;
        });

        BossConfig config = service.loadBossConfig();
        assertEquals(List.of("406", "404"), config.getSalary());
        assertEquals(List.of("105", "104"), config.getExperience());
    }

    @Test
    void loadBossConfigUsesBuiltInDictionaryWhenOptionsMissing() {
        BossConfigEntity entity = new BossConfigEntity();
        entity.setSalary("[5-10K,20-50K]");
        entity.setExperience("[在校/应届,1年以内]");

        when(configMapper.selectOne(any())).thenReturn(entity);
        when(optionMapper.selectOne(any())).thenReturn(null);

        BossConfig config = service.loadBossConfig();
        assertEquals(List.of("404", "406"), config.getSalary());
        assertEquals(List.of("102", "103"), config.getExperience());
    }
}
