package com.activityassistant.service;

import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.security.DecryptValidated;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import com.activityassistant.support.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import java.util.Map;

@Service
public class ContactService {
    private final JdbcTemplate db;
    private final SecurityKeys keys;

    public ContactService(JdbcTemplate db, SecurityKeys keys) {
        this.db = db;
        this.keys = keys;
    }

    public static String label(AccountPrincipal actor, long version) {
        return "emergency-phone:" + actor.id() + ":" + version;
    }

    @Transactional
    @DecryptValidated(pattern="1[3-9][0-9]{9}")
    public void save(AccountPrincipal actor, long version, String phone) {
        // Serialize with account deletion, whose trigger erases the stored contact.
        if (db.queryForList("select id from accounts where id=? and status='active' for update", actor.id()).isEmpty())
            throw ApiException.forbidden("账号不可用");
        String sealed = keys.seal("phone:" + actor.id(),phone);
        int changed = version == 0
                ? db.update("insert into private_contacts(account_id,ciphertext) values (?,?) on conflict do nothing",
                        actor.id(),sealed)
                : db.update("""
                        update private_contacts set ciphertext=?, version=version+1
                        where account_id=? and version=?
                        """,sealed,actor.id(),version);
        if (changed == 0) throw new ApiException(HttpStatus.CONFLICT,"联系电话已更新，请刷新后重试");
    }

    public Map<String,Object> read(AccountPrincipal actor) throws java.security.GeneralSecurityException {
        if (!keys.configured()) return Map.of("configured",false);
        var rows = db.queryForList("select ciphertext,version from private_contacts where account_id=?",actor.id());
        String masked = "";
        long version = 0;
        if (!rows.isEmpty()) {
            version = ((Number) rows.getFirst().get("version")).longValue();
            String phone = keys.open("phone:" + actor.id(),(String) rows.getFirst().get("ciphertext"));
            masked = phone.substring(0,3) + "****" + phone.substring(7);
        }
        return Map.of("configured",true,"key",keys.publicKey(),"masked",masked,
                "version",version,"label",label(actor,version));
    }
}
