package com.activityassistant.service;

import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.security.DecryptValidated;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.Map;

@Service
public class ContactService {
    private final JdbcTemplate db;
    private final SecurityKeys keys;

    public ContactService(JdbcTemplate db, SecurityKeys keys) {
        this.db = db;
        this.keys = keys;
    }

    @DecryptValidated(pattern="1[3-9][0-9]{9}")
    public void save(AccountPrincipal actor, String phone) {
        db.update("""
                insert into private_contacts(account_id,ciphertext) values (?,?)
                on conflict (account_id) do update set ciphertext=excluded.ciphertext
                """,actor.id(),keys.seal("phone:" + actor.id(),phone));
    }

    public Map<String,Object> read(AccountPrincipal actor) throws java.security.GeneralSecurityException {
        if (!keys.configured()) return Map.of("configured",false);
        var rows = db.queryForList("select ciphertext from private_contacts where account_id=?",String.class,actor.id());
        String masked = "";
        if (!rows.isEmpty()) {
            String phone = keys.open("phone:" + actor.id(),rows.getFirst());
            masked = phone.substring(0,3) + "****" + phone.substring(7);
        }
        return Map.of("configured",true,"key",keys.publicKey(),"masked",masked);
    }
}
