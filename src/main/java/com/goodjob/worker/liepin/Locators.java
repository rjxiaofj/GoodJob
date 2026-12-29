// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
package com.goodjob.worker.liepin;

/**
 * 猎聘网页元素定位器
 * 集中管理所有页面元素的定位表达式
 */
public class Locators {
    // 搜索结果页相关元素（分页与弹窗）
    public static final String PAGINATION_BOX = ".list-pagination-box";
    // Ant Design v5 中下一页为 li.ant-pagination-next 内的按钮
    public static final String NEXT_PAGE = "li.ant-pagination-next";
    public static final String SUBSCRIBE_CLOSE_BTN = "div[class*='subscribe-close-btn']";

    // 岗位列表容器（用于遍历卡片和定位按钮）
    // 猎聘前端改版：class 由 job-card-pc-container 变为 jobCardPcContainer（同时兼容旧名）
    public static final String JOB_CARDS = "div[class*='jobCardPcContainer'], div[class*='job-card-pc-container']";

    // 空态提示文本（搜索结果为空时页面可能不渲染分页控件）
    public static final String EMPTY_STATE_TEXT_1 = "暂无相关职位";
    public static final String EMPTY_STATE_TEXT_2 = "没有找到相关职位";
    public static final String EMPTY_STATE_TEXT_3 = "暂无职位";

    // 聊天相关元素（用于检测聊天窗口并关闭）
    public static final String CHAT_HEADER = ".__im_basic__header-wrap";
    public static final String CHAT_CLOSE = "div.__im_basic__contacts-title svg";

    // 聊天输入框（兼容 textarea 与 contenteditable 编辑器两种结构）
    public static final String CHAT_INPUT = ".__im_basic__input-wrap textarea, .__im_basic__editor textarea, "
            + "div.__im_basic__input[contenteditable='true'], textarea[placeholder*='请输入'], div[contenteditable='true']";

    // 聊天发送按钮（找不到时回退为 Enter 键发送）
    public static final String CHAT_SEND_BTN = "button:has-text('发送'), .__im_basic__send-btn";

    // 常见 IM 浮层/聊天窗口兜底选择器（猎聘改版或不同入口下类名可能变化）
    public static final String[] CHAT_WINDOW_SELECTORS = {
            ".__im_basic__header-wrap",
            ".__im_basic__contacts-title",
            "[class*='__im_basic__']",
            "[class*='im-basic']",
            "[class*='im-window']",
            "[class*='chat-drawer']",
            "[class*='chat-modal']",
            ".ant-drawer-open .ant-drawer-content",
            ".ant-modal-wrap:not([style*='display: none']) .ant-modal-content"
    };

    // 关闭聊天窗口的兜底选择器（按优先级依次尝试，最后再使用 ESC 键）
    public static final String[] CHAT_CLOSE_SELECTORS = {
            CHAT_CLOSE,
            ".__im_basic__close",
            ".__im_basic__header-wrap [class*='close']",
            ".__im_basic__contacts-title [class*='close']",
            "[class*='im-basic'] [class*='close']",
            "[class*='im'] [class*='close-icon']",
            ".ant-modal-close",
            ".ant-drawer-close",
            "button[aria-label='Close']",
            "button[aria-label='close']",
            "[class*='chat'] [class*='close']"
    };
}
