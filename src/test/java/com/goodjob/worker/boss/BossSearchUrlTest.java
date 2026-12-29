// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.boss;

import com.goodjob.worker.utils.JobUtils;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BossSearchUrlTest {

    private static List<String> list(String... values) {
        return Arrays.asList(values);
    }

    @Test
    void buildSearchUrlIncludesMultiSalaryAndExperience() {
        BossConfig config = new BossConfig();
        config.setCityCode(list("101010100"));
        config.setSalary(list("404", "405", "406"));
        config.setExperience(list("105", "104"));

        String url = Boss.buildSearchUrl(config, "101010100");
        assertTrue(url.startsWith("https://www.zhipin.com/web/geek/jobs?"));
        assertTrue(url.contains("city=101010100"));
        assertTrue(url.contains("salary=404,405,406"));
        assertTrue(url.contains("experience=105,104"));
    }

    @Test
    void buildSearchUrlIgnoresZeroWhenMixedWithConcreteOptions() {
        BossConfig config = new BossConfig();
        config.setSalary(list("0", "405", "406"));
        config.setExperience(list("0", "104"));

        String url = Boss.buildSearchUrl(config, "101010100");
        assertTrue(url.contains("salary=405,406"));
        assertFalse(url.contains("salary=0"));
        assertTrue(url.contains("experience=104"));
        assertFalse(url.contains("experience=0"));
    }

    @Test
    void buildSearchUrlOmitsParamsWhenUnlimitedOrEmpty() {
        BossConfig config = new BossConfig();
        config.setSalary(list("0"));
        config.setExperience(list("0"));

        String url = Boss.buildSearchUrl(config, "101010100");
        assertFalse(url.contains("salary="));
        assertFalse(url.contains("experience="));
    }

    @Test
    void appendListParamHandlesUnlimitedMix() {
        assertEquals("", JobUtils.appendListParam("salary", null));
        assertEquals("", JobUtils.appendListParam("salary", List.of()));
        assertEquals("", JobUtils.appendListParam("salary", list("0")));
        assertEquals("", JobUtils.appendListParam("salary", list(" ", "0")));
        assertEquals("&salary=405,406", JobUtils.appendListParam("salary", list("0", "405", "406")));
        assertEquals("&salary=404", JobUtils.appendListParam("salary", list(" 404 ")));
    }
}
