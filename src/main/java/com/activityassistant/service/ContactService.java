package com.activityassistant.service;

import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.security.DecryptValidated;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import com.activityassistant.support.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import java.util.Map;

/** 个人紧急联系电话的读写入口。只处理当前登录账号，和短信登录使用的号码分开存储。 */
@Service
public class ContactService {
    private final JdbcTemplate db;
    private final SecurityKeys keys;

    // 由数据库负责版本比较，密钥组件负责加密，两部分职责分开，便于测试冲突与密文损坏。
    public ContactService(JdbcTemplate db, SecurityKeys keys) {
        this.db = db;
        this.keys = keys;
    }

    // OAEP 标签绑定用途、账号、表单版本。浏览器加密时使用 GET 返回的相同字节序列。
    public static String label(AccountPrincipal actor, long version) {
        return "emergency-phone:" + actor.id() + ":" + version;
    }

    // 控制器传入密文。解密切面匹配 11 位手机号后替换参数，所以方法体内的 phone 已是明文。
    @Transactional
    @DecryptValidated(pattern="1[3-9][0-9]{9}")
    public void save(AccountPrincipal actor, long version, String phone) {
        // 锁定有效账号，使保存与注销串行执行。注销触发器会清除旧号码，已注销账号不能再插入。
        if (db.queryForList("select id from accounts where id=? and status='active' for update", actor.id()).isEmpty())
            throw ApiException.forbidden("账号不可用");
        // 入库前用 AES-GCM 重新加密。附加认证数据中包含账号 ID，将密文移到另一账号会导致认证失败。
        String sealed = keys.seal("phone:" + actor.id(),phone);
        // 版本 0 表示首次填写。两个请求同时插入时只有一个能成功，另一个由唯一约束拦下。
        // 后续保存必须匹配旧版本，并在同一条 UPDATE 内递增版本，防止旧请求覆盖新号码。
        int changed = version == 0
                ? db.update("insert into private_contacts(account_id,ciphertext) values (?,?) on conflict do nothing",
                        actor.id(),sealed)
                : db.update("""
                        update private_contacts set ciphertext=?, version=version+1
                        where account_id=? and version=?
                        """,sealed,actor.id(),version);
        // 插入冲突和过期版本都会使影响行数为零。返回 409，引导前端重新读取当前表单。
        if (changed == 0) throw new ApiException(HttpStatus.CONFLICT,"联系电话已更新，请刷新后重试");
    }

    // 读接口没有目标账号参数，只允许读取 actor 自己的记录。
    public Map<String,Object> read(AccountPrincipal actor) throws java.security.GeneralSecurityException {
        // 未配置数据密钥时前端隐藏输入框，避免明文降级保存。
        if (!keys.configured()) return Map.of("configured",false);
        var rows = db.queryForList("select ciphertext,version from private_contacts where account_id=?",actor.id());
        // 首次访问没有数据库记录，返回空的脱敏值和版本 0。
        String masked = "";
        long version = 0;
        // 有记录时取出同一行的版本与密文，使用与保存时一致的账号上下文解密。
        if (!rows.isEmpty()) {
            version = ((Number) rows.getFirst().get("version")).longValue();
            String phone = keys.open("phone:" + actor.id(),(String) rows.getFirst().get("ciphertext"));
            // 响应只显示前三位和后四位。完整号码不返回给浏览器。
            masked = phone.substring(0,3) + "****" + phone.substring(7);
        }
        // 公钥用于加密下次提交，label 与 version 必须配套。保存成功后旧标签不再适用于新版本。
        return Map.of("configured",true,"key",keys.publicKey(),"masked",masked,
                "version",version,"label",label(actor,version));
    }
}
