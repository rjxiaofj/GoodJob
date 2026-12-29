// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.boss;

import com.goodjob.application.entity.BossConfigEntity;
import com.goodjob.application.mapper.*;
import com.goodjob.application.service.BossResumeImageService;
import com.goodjob.application.service.BossService;
import com.goodjob.worker.utils.Job;
import com.goodjob.worker.utils.PlaywrightUtil;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BossSendModeTest {
    @TempDir
    Path directory;

    @Test
    void normalizesSendModeAndFallsBackToLegacyFlag() {
        BossConfig config = new BossConfig();
        assertEquals(BossConfig.SEND_MODE_GREETING_ONLY, config.resolveSendMode());
        assertTrue(config.sendsGreeting());
        assertFalse(config.sendsResume());
        assertFalse(config.sendsResumeFirst());

        config.setSendImgResume(true);
        assertEquals(BossConfig.SEND_MODE_GREETING_THEN_RESUME, config.resolveSendMode());
        assertTrue(config.sendsGreeting());
        assertTrue(config.sendsResume());
        assertFalse(config.sendsResumeFirst());

        config.setSendMode(BossConfig.SEND_MODE_RESUME_ONLY);
        assertFalse(config.sendsGreeting());
        assertTrue(config.sendsResume());
        assertFalse(config.sendsResumeFirst());

        config.setSendMode(BossConfig.SEND_MODE_RESUME_THEN_GREETING);
        assertTrue(config.sendsGreeting());
        assertTrue(config.sendsResume());
        assertTrue(config.sendsResumeFirst());

        assertEquals(BossConfig.SEND_MODE_GREETING_ONLY, BossConfig.normalizeSendMode("unknown", false));
        assertEquals(BossConfig.SEND_MODE_GREETING_THEN_RESUME, BossConfig.normalizeSendMode(null, true));
    }

    @Test
    void migratesOldDatabaseSendModeWithoutOverwritingUserChoice() throws Exception {
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + directory.resolve("test.db"));
        BossService service = new BossService(null, null, null, null, null, source);
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE boss_config (id INTEGER PRIMARY KEY, say_hi TEXT, send_img_resume INTEGER)");
            statement.execute("INSERT INTO boss_config VALUES (1, '仅招呼语', 0)");
            statement.execute("INSERT INTO boss_config VALUES (2, '原先后顺序', 1)");
            service.ensureRepeatChatColumn();
            try (var rows = statement.executeQuery("SELECT send_mode FROM boss_config ORDER BY id")) {
                assertTrue(rows.next());
                assertEquals(BossConfig.SEND_MODE_GREETING_ONLY, rows.getString(1));
                assertTrue(rows.next());
                assertEquals(BossConfig.SEND_MODE_GREETING_THEN_RESUME, rows.getString(1));
            }
            statement.execute("UPDATE boss_config SET send_mode = 'resume_then_greeting' WHERE id = 2");
            service.ensureRepeatChatColumn();
            try (var rows = statement.executeQuery("SELECT send_mode FROM boss_config WHERE id = 2")) {
                assertTrue(rows.next());
                assertEquals(BossConfig.SEND_MODE_RESUME_THEN_GREETING, rows.getString(1));
            }
        }
    }

    @Test
    void selectiveSaveStoresSendModeAndSyncsLegacyFlag() {
        BossConfigMapper mapper = mock(BossConfigMapper.class);
        BossConfigEntity existing = new BossConfigEntity();
        existing.setId(1L);
        when(mapper.selectOne(any())).thenReturn(existing);
        BossService service = new BossService(null, null, mapper, null, null, null);

        BossConfigEntity patch = new BossConfigEntity();
        patch.setSendMode(BossConfig.SEND_MODE_RESUME_THEN_GREETING);
        BossConfigEntity saved = service.saveOrUpdateFirstSelective(patch);
        assertEquals(BossConfig.SEND_MODE_RESUME_THEN_GREETING, saved.getSendMode());
        assertEquals(1, saved.getSendImgResume());

        BossConfigEntity onlyGreeting = new BossConfigEntity();
        onlyGreeting.setSendMode(BossConfig.SEND_MODE_GREETING_ONLY);
        saved = service.saveOrUpdateFirstSelective(onlyGreeting);
        assertEquals(BossConfig.SEND_MODE_GREETING_ONLY, saved.getSendMode());
        assertEquals(0, saved.getSendImgResume());
    }

    @Test
    void greetingOnlySkipsImageResume() throws Exception {
        Fixture fixture = fixture(BossConfig.SEND_MODE_GREETING_ONLY);
        assertEquals(true, fixture.submit());
        verify(fixture.input).click();
        verify(fixture.input).fill("您好，希望进一步沟通。");
        verify(fixture.send).click();
        verify(fixture.resumeImageService, never()).getCurrentImagePath();
    }

    @Test
    void resumeOnlySkipsGreetingText() throws Exception {
        Fixture fixture = fixture(BossConfig.SEND_MODE_RESUME_ONLY);
        assertEquals(false, fixture.submit());
        verify(fixture.resumeImageService).getCurrentImagePath();
        verify(fixture.input, never()).click();
        verify(fixture.input, never()).fill(anyString());
        verify(fixture.send, never()).click();
    }

    @Test
    void resumeThenGreetingSendsImageBeforeGreeting() throws Exception {
        Fixture fixture = fixture(BossConfig.SEND_MODE_RESUME_THEN_GREETING);
        assertEquals(true, fixture.submit());
        InOrder order = inOrder(fixture.resumeImageService, fixture.input);
        order.verify(fixture.resumeImageService).getCurrentImagePath();
        order.verify(fixture.input).click();
        verify(fixture.input).fill("您好，希望进一步沟通。");
        verify(fixture.send).click();
    }

    @Test
    void greetingThenResumeKeepsOriginalOrder() throws Exception {
        Fixture fixture = fixture(BossConfig.SEND_MODE_GREETING_THEN_RESUME);
        assertEquals(true, fixture.submit());
        InOrder order = inOrder(fixture.input, fixture.resumeImageService);
        order.verify(fixture.input).click();
        order.verify(fixture.resumeImageService).getCurrentImagePath();
        verify(fixture.send).click();
    }

    private Fixture fixture(String sendMode) throws Exception {
        BossService service = mock(BossService.class);
        BossResumeImageService resumeImageService = mock(BossResumeImageService.class);
        when(resumeImageService.getCurrentImagePath()).thenReturn(Optional.empty());
        Boss boss = new Boss(service, null, resumeImageService);
        BossConfig config = new BossConfig();
        config.setSayHi("您好，希望进一步沟通。");
        config.setSendMode(sendMode);
        boss.setConfig(config);

        Page listing = mock(Page.class);
        Page detail = mock(Page.class);
        BrowserContext context = mock(BrowserContext.class);
        Locator more = mock(Locator.class);
        Locator button = mock(Locator.class);
        Locator input = mock(Locator.class);
        Locator send = mock(Locator.class);
        when(listing.locator(anyString())).thenReturn(more);
        when(more.count()).thenReturn(1);
        when(more.first()).thenReturn(more);
        when(more.getAttribute("href")).thenReturn("/job_detail/test.html");
        when(listing.context()).thenReturn(context);
        when(context.newPage()).thenReturn(detail);
        when(detail.locator("a.btn-startchat, a.op-btn-chat")).thenReturn(button);
        when(button.count()).thenReturn(1);
        when(button.first()).thenReturn(button);
        when(button.textContent()).thenReturn("立即沟通");
        when(detail.locator(BossChatNavigator.INPUT)).thenReturn(input);
        when(input.count()).thenReturn(1);
        when(input.first()).thenReturn(input);
        when(input.isVisible()).thenReturn(true);
        when(input.evaluate(anyString())).thenReturn("textarea");
        when(detail.locator("div.send-message, button[type='send'].btn-send, button.btn-send")).thenReturn(send);
        when(send.count()).thenReturn(1);
        when(send.first()).thenReturn(send);
        boss.setPage(listing);
        return new Fixture(boss, resumeImageService, detail, input, send);
    }

    private record Fixture(Boss boss, BossResumeImageService resumeImageService,
                           Page detail, Locator input, Locator send) {
        boolean submit() throws Exception {
            var submission = Boss.class.getDeclaredMethod("resumeSubmission", String.class, Job.class);
            submission.setAccessible(true);
            try (var ignored = mockStatic(PlaywrightUtil.class);
                 var navigators = mockConstruction(BossChatNavigator.class, (navigator, construction) -> {
                     when(navigator.open(any(), anyBoolean(), anyBoolean(), any(), anyLong())).thenAnswer(invocation -> {
                         boss.setPage(detail);
                         return new BossChatNavigator.Chat(detail, input, false);
                     });
                 })) {
                return (boolean) submission.invoke(boss, "Java", new Job());
            }
        }
    }
}
