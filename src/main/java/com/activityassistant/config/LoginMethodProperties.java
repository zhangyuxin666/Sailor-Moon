// 读取微信扫码和短信登录相关配置。

package com.activityassistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.login")
public record LoginMethodProperties(
        String wechatAppId, String wechatAppSecret,
        String smsAccessKeyId, String smsAccessKeySecret, String smsSignName,
        String smsTemplateCode, String smsSchemeName,
        String mailHost, int mailPort, String mailUsername, String mailPassword,
        String mailFrom, String mailFromName, boolean mailSsl
) {
    public boolean wechatEnabled() {
        return present(wechatAppId) && present(wechatAppSecret);
    }

    public boolean phoneEnabled() {
        return present(smsAccessKeyId) && present(smsAccessKeySecret)
                && present(smsSignName) && present(smsTemplateCode);
    }

    public boolean emailEnabled() {
        return present(mailHost) && mailPort > 0 && present(mailUsername)
                && present(mailPassword) && present(mailFrom);
    }

    public String mailSenderName() {
        return present(mailFromName) ? mailFromName : "活动管家";
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }
}
