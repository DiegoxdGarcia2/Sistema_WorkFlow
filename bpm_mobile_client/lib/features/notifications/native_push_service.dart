import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

class _DedupeRecord {
  final String source;
  final DateTime timestamp;

  const _DedupeRecord({
    required this.source,
    required this.timestamp,
  });
}

/// Deduplicador entre fuentes (`ws` vs `fcm`) para evitar notificaciones duplicadas
/// cuando Cloud Run envía simultáneamente WebSocket STOMP y Firebase FCM.
class PushDeduplicator {
  final Duration window;
  final Map<String, _DedupeRecord> _entries = {};

  PushDeduplicator({this.window = const Duration(seconds: 6)});

  static String buildKey({
    required String type,
    required String tramiteId,
    required String message,
  }) {
    return '${type.toUpperCase().trim()}|${tramiteId.trim()}|${message.trim()}';
  }

  /// Retorna `true` si la notificación proviene de una fuente distinta (`ws` vs `fcm`)
  /// con la misma clave dentro de [window], consumiendo el par para no suprimir envíos posteriores.
  bool shouldSuppress({
    required String key,
    required String source,
    DateTime? now,
  }) {
    final currentNow = now ?? DateTime.now();
    _entries.removeWhere((_, record) => currentNow.difference(record.timestamp) > window);

    final existing = _entries[key];
    if (existing != null &&
        existing.source != source &&
        currentNow.difference(existing.timestamp) <= window) {
      _entries.remove(key);
      return true;
    }

    _entries[key] = _DedupeRecord(source: source, timestamp: currentNow);
    return false;
  }
}

/// Puente nativo hacia Android para crear el canal `smartflow_push_channel` (`IMPORTANCE_HIGH`)
/// y publicar banners heads-up del sistema incluso cuando la app está en primer plano.
class NativePushService {
  static const MethodChannel _channel = MethodChannel('com.smartflow.bpm/native_push');
  static final PushDeduplicator deduplicator = PushDeduplicator();
  static bool _tapHandlerInitialized = false;

  static Future<void> ensureChannel() async {
    if (kIsWeb) return;
    try {
      await _channel.invokeMethod<bool>('ensureChannel');
    } catch (e) {
      debugPrint('[NativePushService] Error creando canal de notificación: $e');
    }
  }

  static Future<void> initTapHandler(
    void Function(String tramiteId, String type) onTap,
  ) async {
    if (kIsWeb) return;

    if (!_tapHandlerInitialized) {
      _channel.setMethodCallHandler((call) async {
        if (call.method == 'onNotificationTap') {
          final args = call.arguments is Map
              ? Map<Object?, Object?>.from(call.arguments as Map)
              : const <Object?, Object?>{};
          final tramiteId = args['tramiteId']?.toString() ?? '';
          final type = args['type']?.toString() ?? '';
          onTap(tramiteId, type);
        }
      });
      _tapHandlerInitialized = true;
    }

    try {
      final initialTap = await _channel.invokeMethod<dynamic>('getInitialTap');
      if (initialTap is Map) {
        final tramiteId = initialTap['tramiteId']?.toString() ?? '';
        final type = initialTap['type']?.toString() ?? '';
        if (tramiteId.isNotEmpty || type.isNotEmpty) {
          onTap(tramiteId, type);
        }
      }
    } catch (e) {
      debugPrint('[NativePushService] Error consultando tap inicial: $e');
    }
  }

  static Future<bool> showSystemNotification({
    required String title,
    required String body,
    required String type,
    required String tramiteId,
  }) async {
    if (kIsWeb) return false;
    try {
      final res = await _channel.invokeMethod<bool>('showNotification', {
        'title': title,
        'body': body,
        'type': type,
        'tramiteId': tramiteId,
      });
      return res == true;
    } catch (e) {
      debugPrint('[NativePushService] Error publicando notificación nativa: $e');
      return false;
    }
  }
}
