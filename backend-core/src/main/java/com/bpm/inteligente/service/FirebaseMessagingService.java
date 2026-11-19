package com.bpm.inteligente.service;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.AndroidNotification;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.Notification;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;

@Slf4j
@Service
public class FirebaseMessagingService {

    public boolean isFirebaseReady() {
        return !FirebaseApp.getApps().isEmpty();
    }

    public String enviarNotificacionPushConResultado(
            String fcmToken,
            String title,
            String body,
            Map<String, String> data) throws Exception {
        if (!isFirebaseReady()) {
            throw new IllegalStateException(
                    "Firebase Admin SDK no está inicializado (archivo credenciales faltante).");
        }
        if (fcmToken == null || fcmToken.trim().isEmpty()) {
            throw new IllegalArgumentException("Token FCM nulo o vacío.");
        }

        AndroidConfig androidConfig = AndroidConfig.builder()
                .setPriority(AndroidConfig.Priority.HIGH)
                .setNotification(AndroidNotification.builder()
                        .setChannelId("smartflow_push_channel")
                        .setSound("default")
                        .setColor("#EA580C")
                        .build())
                .build();

        Message message = Message.builder()
                .setToken(fcmToken.trim())
                .setNotification(Notification.builder()
                        .setTitle(title)
                        .setBody(body)
                        .build())
                .setAndroidConfig(androidConfig)
                .putAllData(data != null ? data : Map.of())
                .build();

        log.info("Enviando notificación push FCM a token registrado.");
        String response = FirebaseMessaging.getInstance().send(message);
        log.info("Notificación push FCM enviada exitosamente. ID de respuesta: {}", response);
        return response;
    }

    public void enviarNotificacionPush(String fcmToken, String title, String body, Map<String, String> data) {
        if (!isFirebaseReady()) {
            log.warn("⚠️ Se intentó enviar notificación push pero Firebase Admin SDK no está inicializado (archivo credenciales faltante).");
            return;
        }
        if (fcmToken == null || fcmToken.trim().isEmpty()) {
            log.warn("⚠️ Token FCM nulo o vacío, omitiendo envío push.");
            return;
        }
        try {
            enviarNotificacionPushConResultado(fcmToken, title, body, data);
        } catch (Exception e) {
            log.error("❌ Fallo al enviar notificación push FCM", e);
        }
    }
}
