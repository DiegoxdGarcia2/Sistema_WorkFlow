import 'package:firebase_core/firebase_core.dart';
import 'package:firebase_messaging/firebase_messaging.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:hive_flutter/hive_flutter.dart';
import '../../core/models/tramite_model.dart';
import '../../core/navigation/navigation_service.dart';
import '../../core/network/network_provider.dart';
import '../sync/sync_worker.dart';
import '../tramites/prerequisitos_screen.dart';
import '../tramites/tramite_tracking_screen.dart';
import 'native_push_service.dart';
import 'notification_overlay_service.dart';
import 'websocket_notification_service.dart';

@pragma('vm:entry-point')
Future<void> _firebaseMessagingBackgroundHandler(RemoteMessage message) async {
  await Firebase.initializeApp();
  debugPrint('[FCM-Background] Notificación recibida: ${message.messageId}');
}

final fcmServiceProvider = Provider<FcmService>((ref) {
  return FcmService(ref);
});

class FcmService {
  final Ref _ref;
  bool _isInitialized = false;
  Future<void>? _pendingTokenSync;
  String? _lastSyncedUserTokenKey;

  FcmService(this._ref);

  Future<void> init() async {
    if (kIsWeb) return;
    if (_isInitialized) return;

    try {
      await NativePushService.ensureChannel();
      await NativePushService.initTapHandler(_navigateToTramiteByData);

      FirebaseMessaging.onBackgroundMessage(_firebaseMessagingBackgroundHandler);

      final messaging = FirebaseMessaging.instance;
      final settings = await messaging.requestPermission(
        alert: true,
        badge: true,
        sound: true,
      );
      debugPrint('[FCM] Estado de permisos: ${settings.authorizationStatus}');

      await messaging.setForegroundNotificationPresentationOptions(
        alert: true,
        badge: true,
        sound: true,
      );

      FirebaseMessaging.onMessage.listen((RemoteMessage message) async {
        debugPrint('[FCM-Foreground] Mensaje recibido: ${message.notification?.title}');
        await _handleMessage(message);
      });

      FirebaseMessaging.onMessageOpenedApp.listen((RemoteMessage message) {
        _navigateToTramite(message);
      });

      final initialMessage = await messaging.getInitialMessage();
      if (initialMessage != null) {
        _navigateToTramite(initialMessage);
      }

      messaging.onTokenRefresh.listen((newToken) {
        _sendTokenToBackend(newToken, force: true);
      });

      _isInitialized = true;
      await registerTokenOnBackend();
    } catch (e, s) {
      debugPrint('[FCM] Falló inicialización: $e\n$s');
    }
  }

  Future<String?> getCurrentToken() async {
    if (kIsWeb) return null;
    try {
      return await FirebaseMessaging.instance.getToken();
    } catch (_) {
      return null;
    }
  }

  String? _resolveUserId() {
    final profileId = _ref.read(userProfileProvider)?.id;
    if (profileId != null && profileId.isNotEmpty) {
      return profileId;
    }
    try {
      final box = Hive.box('auth_box');
      final jwtToken = box.get('token') as String?;
      return decodeJwtClaims(jwtToken)?['id']?.toString();
    } catch (_) {
      return null;
    }
  }

  Future<void> _sendTokenToBackend(String fcmToken, {bool force = false}) async {
    final token = _ref.read(authTokenProvider);
    final realUserId = _resolveUserId();
    if (realUserId == null || realUserId.isEmpty || token == null) return;

    final syncKey = '$realUserId|$fcmToken';
    if (!force && _lastSyncedUserTokenKey == syncKey) return;
    if (_pendingTokenSync != null) {
      if (!force) return _pendingTokenSync!;
      await _pendingTokenSync;
    }

    final future = () async {
      try {
        final dio = _ref.read(dioProvider);
        await dio.put('/usuarios/$realUserId/fcm-token', data: {'token': fcmToken});
        _lastSyncedUserTokenKey = syncKey;
        debugPrint('[FCM] Token registrado exitosamente para usuario $realUserId');
      } catch (e) {
        debugPrint('[FCM] Error enviando token al backend: $e');
      } finally {
        _pendingTokenSync = null;
      }
    }();

    _pendingTokenSync = future;
    return future;
  }

  Future<void> registerTokenOnBackend() async {
    if (kIsWeb) return;
    final token = _ref.read(authTokenProvider);
    final realUserId = _resolveUserId();
    if (realUserId == null || realUserId.isEmpty || token == null) {
      return;
    }

    try {
      final fcmToken = await FirebaseMessaging.instance.getToken();
      if (fcmToken == null || fcmToken.isEmpty) return;
      await _sendTokenToBackend(fcmToken);
    } catch (e) {
      debugPrint('[FCM] Error obteniendo/enviando token: $e');
    }
  }

  Future<void> _handleMessage(RemoteMessage message) async {
    try {
      final data = message.data;
      final String title = message.notification?.title ?? 'Actualización de Trámite';
      final String body = message.notification?.body ??
          data['mensaje']?.toString() ??
          'Tu trámite ha cambiado de estado.';
      final String type = data['type']?.toString() ?? 'TRAMITE_ACTUALIZADO';
      final String tramiteId = data['tramiteId']?.toString() ?? '';

      final dedupeKey = PushDeduplicator.buildKey(
        type: type,
        tramiteId: tramiteId,
        message: body,
      );
      if (NativePushService.deduplicator.shouldSuppress(key: dedupeKey, source: 'fcm')) {
        debugPrint('[FCM-Foreground] Notificación ya publicada vía WebSocket. Omitiendo duplicado.');
        return;
      }

      final notificationItem = NotificationItem(
        id: tramiteId.isNotEmpty
            ? tramiteId
            : DateTime.now().millisecondsSinceEpoch.toString(),
        title: title,
        message: body,
        type: type,
        timestamp: DateTime.now(),
        isRead: false,
      );
      _ref.read(notificationListProvider.notifier).addNotification(notificationItem);

      final shownNative = await NativePushService.showSystemNotification(
        title: title,
        body: body,
        type: type,
        tramiteId: tramiteId,
      );

      if (!shownNative) {
        NotificationOverlayService.showNotification(
          title: title,
          message: body,
          type: type,
          onTap: () => _navigateToTramite(message),
        );
      }

      try {
        await _ref.read(syncWorkerProvider).pullTramites();
      } catch (e) {
        debugPrint('[FCM-Foreground] Error refrescando trámites tras FCM: $e');
      }
    } catch (e) {
      debugPrint('[FCM] Error procesando mensaje foreground: $e');
    }
  }

  void _navigateToTramite(RemoteMessage message) {
    final data = message.data;
    final String targetTramiteId = data['tramiteId']?.toString() ?? '';
    final String type = data['type']?.toString() ?? '';
    _navigateToTramiteByData(targetTramiteId, type);
  }

  void _navigateToTramiteByData(String targetTramiteId, String type) {
    try {
      if (targetTramiteId.isEmpty) return;

      final box = Hive.box<TramiteModel>('tramites_box');
      final tramite = box.values.firstWhere(
        (t) =>
            t.codigoSeguimiento == targetTramiteId ||
            t.offlineId == targetTramiteId ||
            t.id == targetTramiteId,
        orElse: () => TramiteModel(
          id: targetTramiteId,
          politicaId: 'Trámite Registrado',
          tenantId: '',
          clienteId: '',
          documentoCliente: '',
          clienteNombre: '',
          offlineId: targetTramiteId,
          usuarioId: '',
          estado: 'EN_PROGRESO',
          syncStatus: 'SYNCED',
        ),
      );

      if (type.toUpperCase() == 'PREREQUISITOS_REQUERIDOS' ||
          type.toUpperCase() == 'DOCUMENTO_REQUERIDO_PASO') {
        navigatorKey.currentState?.push(
          MaterialPageRoute(
            builder: (_) => PrerequisitosScreen(
              tramiteId: targetTramiteId.isNotEmpty
                  ? targetTramiteId
                  : (tramite.id ?? ''),
              tramiteCodigo: tramite.codigoSeguimiento,
            ),
          ),
        );
      } else {
        navigatorKey.currentState?.push(
          MaterialPageRoute(
            builder: (_) => TramiteTrackingScreen(tramite: tramite),
          ),
        );
      }
    } catch (e) {
      debugPrint('[FCM] Error al navegar al trámite: $e');
    }
  }
}
