package com.activityassistant.config;

import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.service.AuthService;
import com.activityassistant.service.ClassChatService;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.HashMap;
import java.util.Optional;

import static org.mockito.Mockito.*;

class ClassChatSocketTest {
    @Test
    void heartbeatIsLocalAndBusinessNotificationsStillCheckAccess() throws Exception {
        var auth = mock(AuthService.class);
        var chat = mock(ClassChatService.class);
        var account = new AccountPrincipal("u", "u", "U", "", "manager", "active", "", 0);
        when(auth.findByRawToken("token")).thenReturn(Optional.of(account));
        when(chat.canEnter("room", account)).thenReturn(true, false);
        var socket = new ClassChatSocket(auth, chat);
        var session = mock(WebSocketSession.class);
        var attributes = new HashMap<String, Object>();
        attributes.put("classId", "room");
        attributes.put("token", "token");
        when(session.getId()).thenReturn("s");
        when(session.isOpen()).thenReturn(true);
        when(session.getAttributes()).thenReturn(attributes);
        socket.afterConnectionEstablished(session);
        verify(session).sendMessage(new TextMessage("messages_changed"));
        clearInvocations(auth, chat, session);
        socket.handleMessage(session, new TextMessage("ping"));
        socket.handleMessage(session, new TextMessage("other"));
        verify(session).sendMessage(new TextMessage("pong"));
        verify(session, times(1)).sendMessage(any());
        verifyNoInteractions(auth, chat);
        socket.messagesChanged(new ClassChatService.MessagesChanged("room"));
        verify(session).close(CloseStatus.POLICY_VIOLATION);
        socket.handleMessage(session, new TextMessage("ping"));
        verify(session, times(1)).sendMessage(any());
    }
}
