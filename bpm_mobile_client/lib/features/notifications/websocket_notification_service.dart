import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:stomp_dart_client/stomp_dart_client.dart';
import 'package:hive_flutter/hive_flutter.dart';
import '../../core/models/tramite_model.dart';
import '../../core/network/network_provider.dart';
import '../../core/network/app_config.dart';
import '../../core/navigation/navigation_service.dart';
import '../sync/sync_worker.dart';
import '../tramites/tramite_tracking_screen.dart';
import '../tramites/prerequisitos_screen.dart';
import 'native_push_service.dart';
import 'notification_overlay_service.dart';

class NotificationItem {
  final String id;
  final String title;
  final String message;
  final String type;
  final DateTime timestamp;
  final bool isRead;

  NotificationItem({
    required this.id,
    required this.title,
    required this.message,
    required this.type,
    required this.timestamp,
    this.isRead = false,
  });

  NotificationItem copyWith({
    String? id,
    String? title,
    String? message,
    String? type,
    DateTime? timestamp,
    bool? isRead,
  }) {
    return NotificationItem(
      id: id ?? this.id,
      title: title ?? this.title,
      message: message ?? this.message,
      type: type ?? this.type,
      timestamp: timestamp ?? this.timestamp,
      isRead: isRead ?? this.isRead,
    );
  }
}

class NotificationListNotifier extends Notifier<List<NotificationItem>> {
  @override
  List<NotificationItem> build() => [];

  void addNotification(NotificationItem item) {
    state = [item, ...state].take(8).toList(); // Keep last 8 notifications
  }

  void markAsRead(String id) {
    state = state.map((item) {
      if (item.id == id) {
        return item.copyWith(isRead: true);
      }
      return item;
    }).toList();
  }

  void clear() {
    state = [];
  }
}

final notificationListProvider = NotifierProvider<NotificationListNotifier, List<NotificationItem>>(() {
  return NotificationListNotifier();
});

// Dynamic unread count computed from the list of notifications
final unreadNotificationsCountProvider = Provider<int>((ref) {
  final list = ref.watch(notificationListProvider);
  return list.where((item) => !item.isRead).length;
});

class WebsocketConnectionStatusNotifier extends Notifier<bool> {
  @override
  bool build() => false;
  void setStatus(bool status) => state = status;
}

final websocketConnectionStatusProvider = NotifierProvider<WebsocketConnectionStatusNotifier, bool>(() {
  return WebsocketConnectionStatusNotifier();
});

final websocketNotificationServiceProvider = Provider<WebsocketNotificationService>((ref) {
  final service = WebsocketNotificationService(ref);
  ref.onDispose(() {
    service.disconnect();
  });
  return service;
});

class WebsocketNotificationService {
  final Ref _ref;
  StompClient? _client;
  bool _isConnected = false;

  WebsocketNotificationService(this._ref);

  void connect() {
    final clienteId = _ref.read(clientIdProvider);
    final token = _ref.read(authTokenProvider);

    debugPrint('[WS-Notification] Intentando conectar. clienteId: $clienteId, token presente: ${token != null}');

    if (clienteId == null || clienteId.isEmpty) {
      debugPrint('[WS-Notification] Sin clienteId registrado. No se puede iniciar conexión.');
      return;
    }

    if (_isConnected) {
      debugPrint('[WS-Notification] Ya se encuentra conectado.');
      return;
    }

    // Clean up any old client configuration in a dead-state
    if (_client != null) {
      debugPrint('[WS-Notification] Limpiando cliente anterior antes de reconectar...');
      try {
        _client!.deactivate();
      } catch (_) {}
      _client = null;
    }

    // Configurar URL según el entorno (producción o local)
    final String wsUrl = AppConfig.wsUrl;

    debugPrint('[WS-Notification] Conectando a $wsUrl para cliente $clienteId...');

    _client = StompClient(
      config: StompConfig(
        url: wsUrl,
        onConnect: (StompFrame frame) => _onConnect(frame, clienteId),
        onWebSocketError: (dynamic error) {
          debugPrint('[WS-Notification] WebSocket Error: ${error.toString()}');
          _ref.read(websocketConnectionStatusProvider.notifier).setStatus(false);
        },
        onStompError: (StompFrame frame) {
          debugPrint('[WS-Notification] STOMP Error: ${frame.body}');
          _ref.read(websocketConnectionStatusProvider.notifier).setStatus(false);
        },
        onDisconnect: (StompFrame frame) {
          _isConnected = false;
          _ref.read(websocketConnectionStatusProvider.notifier).setStatus(false);
          debugPrint('[WS-Notification] Desconectado.');
        },
        stompConnectHeaders: token != null ? {'Authorization': 'Bearer $token'} : {},
        // Omitting webSocketConnectHeaders as it is unsupported on Web and causes handshake errors
      ),
    );

    _client!.activate();
  }

  void _onConnect(StompFrame frame, String clienteId) {
    _isConnected = true;
    _ref.read(websocketConnectionStatusProvider.notifier).setStatus(true);
    final destination = '/topic/tramite/cliente/$clienteId';
    debugPrint('[WS-Notification] Conexión establecida. Suscribiendo a $destination...');

    _client!.subscribe(
      destination: destination,
      callback: (StompFrame frame) {
        if (frame.body != null) {
          debugPrint('[WS-Notification] Mensaje recibido: ${frame.body}');
          _handleMessage(frame.body!);
        }
      },
    );
  }

  Future<void> _handleMessage(String body) async {
    try {
      final data = json.decode(body);
      final String type = data['type'] ?? 'TRAMITE_ACTUALIZADO';
      final payload = data['payload'] as Map<String, dynamic>? ?? {};
      final String message = payload['mensaje'] ?? 'Tu trámite ha cambiado de estado.';
      final String targetTramiteId = (payload['tramiteId'] ?? '').toString();
      final String customTitle = (payload['titulo'] ?? '').toString().trim();

      String title;
      if (customTitle.isNotEmpty) {
        title = customTitle;
      } else {
        switch (type.toUpperCase()) {
          case 'TRAMITE_INICIADO':
            title = 'Nuevo Trámite Iniciado';
            break;
          case 'TRAMITE_EN_PROGRESO':
            title = 'Trámite en Progreso';
            break;
          case 'TRAMITE_PASO_ACTUALIZADO':
            title = 'Trámite Avanzado';
            break;
          case 'TRAMITE_COMPLETADO':
            title = '¡Trámite Completado!';
            break;
          case 'TRAMITE_CANCELADO':
            title = 'Trámite Cancelado';
            break;
          case 'PREREQUISITOS_REQUERIDOS':
            title = 'Documentos Requeridos';
            break;
          case 'DOCUMENTO_REQUERIDO_PASO':
            title = 'Se Requiere un Documento';
            break;
          default:
            title = 'Actualización de Trámite';
        }
      }

      // Guardar la notificación en el estado local de Riverpod
      final notificationItem = NotificationItem(
        id: targetTramiteId.isNotEmpty
            ? targetTramiteId
            : DateTime.now().millisecondsSinceEpoch.toString(),
        title: title,
        message: message,
        type: type,
        timestamp: DateTime.now(),
        isRead: false,
      );

      void onNotificationTap() {
        try {
          _ref.read(notificationListProvider.notifier).markAsRead(notificationItem.id);

          final box = Hive.box<TramiteModel>('tramites_box');
          final tramite = box.values.firstWhere(
            (t) =>
                t.codigoSeguimiento == targetTramiteId ||
                t.offlineId == targetTramiteId ||
                t.id == targetTramiteId,
            orElse: () => TramiteModel(
              id: targetTramiteId,
              politicaId: 'Instalación de Medidor Eléctrico',
              tenantId: '',
              clienteId: '',
              documentoCliente: '',
              clienteNombre: '',
              offlineId: '',
              usuarioId: '',
              estado: 'EN_PROGRESO',
              syncStatus: 'SYNCED',
            ),
          );

          if (type.toUpperCase() == 'PREREQUISITOS_REQUERIDOS' ||
              type.toUpperCase() == 'DOCUMENTO_REQUERIDO_PASO') {
            navigatorKey.currentState?.push(
              MaterialPageRoute(
                builder: (context) => PrerequisitosScreen(
                  tramiteId: targetTramiteId.isNotEmpty ? targetTramiteId : (tramite.id ?? ''),
                  tramiteCodigo: tramite.codigoSeguimiento,
                ),
              ),
            );
          } else {
            navigatorKey.currentState?.push(
              MaterialPageRoute(
                builder: (context) => TramiteTrackingScreen(tramite: tramite),
              ),
            );
          }
        } catch (e) {
          debugPrint('[WS-Notification] Error al navegar al tramite desde notificacion: $e');
        }
      }

      if (kIsWeb) {
        _ref.read(notificationListProvider.notifier).addNotification(notificationItem);
        NotificationOverlayService.showNotification(
          title: title,
          message: message,
          type: type,
          onTap: onNotificationTap,
        );
      } else {
        final bool isForeground =
            WidgetsBinding.instance.lifecycleState == AppLifecycleState.resumed;
        final dedupeKey = PushDeduplicator.buildKey(
          type: type,
          tramiteId: targetTramiteId,
          message: message,
        );

        if (!isForeground) {
          // App minimizada o en segundo plano: Android FCM nativo ya despliega el push del sistema
          _ref.read(notificationListProvider.notifier).addNotification(notificationItem);
        } else if (!NativePushService.deduplicator.shouldSuppress(key: dedupeKey, source: 'ws')) {
          _ref.read(notificationListProvider.notifier).addNotification(notificationItem);
          final shownNative = await NativePushService.showSystemNotification(
            title: title,
            body: message,
            type: type,
            tramiteId: targetTramiteId,
          );
          if (!shownNative) {
            NotificationOverlayService.showNotification(
              title: title,
              message: message,
              type: type,
              onTap: onNotificationTap,
            );
          }
        }
      }

      // Auto-actualizar la lista de trámites localmente
      await _ref.read(syncWorkerProvider).pullTramites();

      // Force invalidate the tracking provider for this tramite to trigger reload
      try {
        final box = Hive.box<TramiteModel>('tramites_box');
        final tramite = box.values.firstWhere(
          (t) =>
              t.codigoSeguimiento == targetTramiteId ||
              t.offlineId == targetTramiteId ||
              t.id == targetTramiteId,
          orElse: () => TramiteModel(
            id: targetTramiteId,
            politicaId: 'Instalación de Medidor Eléctrico',
            tenantId: '',
            clienteId: '',
            documentoCliente: '',
            clienteNombre: '',
            offlineId: '',
            usuarioId: '',
            estado: 'EN_PROGRESO',
            syncStatus: 'SYNCED',
          ),
        );
        _ref.invalidate(trackingProvider(tramite));
      } catch (e) {
        debugPrint('[WS-Notification] Error al invalidar trackingProvider: $e');
      }
    } catch (e) {
      debugPrint('[WS-Notification] Error al procesar mensaje: $e');
    }
  }

  void disconnect() {
    if (_client != null) {
      debugPrint('[WS-Notification] Desconectando WebSocket...');
      try {
        _client!.deactivate();
      } catch (_) {}
      _client = null;
      _isConnected = false;
      _ref.read(websocketConnectionStatusProvider.notifier).setStatus(false);
    }
  }
}
