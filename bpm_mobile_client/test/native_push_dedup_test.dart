import 'package:bpm_mobile_client/features/notifications/native_push_service.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('PushDeduplicator', () {
    test('suprime duplicado cross-source (ws -> fcm) dentro de la ventana de 6s', () {
      final deduplicator = PushDeduplicator(window: const Duration(seconds: 6));
      final baseTime = DateTime(2026, 11, 19, 14, 0, 0);
      final key = PushDeduplicator.buildKey(
        type: 'TRAMITE_PASO_ACTUALIZADO',
        tramiteId: 'tram-101',
        message: 'Tu trámite avanzó',
      );

      expect(deduplicator.shouldSuppress(key: key, source: 'ws', now: baseTime), isFalse);
      expect(
        deduplicator.shouldSuppress(
          key: key,
          source: 'fcm',
          now: baseTime.add(const Duration(seconds: 2)),
        ),
        isTrue,
      );
    });

    test('permite envíos consecutivos repetidos desde la misma fuente (simulacros seguidos)', () {
      final deduplicator = PushDeduplicator(window: const Duration(seconds: 6));
      final baseTime = DateTime(2026, 11, 19, 14, 0, 0);
      final key = PushDeduplicator.buildKey(
        type: 'TRAMITE_PASO_ACTUALIZADO',
        tramiteId: 'tram-101',
        message: 'Tu trámite avanzó',
      );

      expect(deduplicator.shouldSuppress(key: key, source: 'ws', now: baseTime), isFalse);
      expect(
        deduplicator.shouldSuppress(
          key: key,
          source: 'ws',
          now: baseTime.add(const Duration(seconds: 1)),
        ),
        isFalse,
      );
      expect(
        deduplicator.shouldSuppress(
          key: key,
          source: 'fcm',
          now: baseTime.add(const Duration(seconds: 2)),
        ),
        isTrue,
      );
    });

    test('al consumirse el par ws+fcm permite un nuevo par posterior sin suprimirlo', () {
      final deduplicator = PushDeduplicator(window: const Duration(seconds: 6));
      final baseTime = DateTime(2026, 11, 19, 14, 0, 0);
      final key = PushDeduplicator.buildKey(
        type: 'TRAMITE_COMPLETADO',
        tramiteId: 'tram-202',
        message: 'Tu solicitud fue aprobada',
      );

      expect(deduplicator.shouldSuppress(key: key, source: 'ws', now: baseTime), isFalse);
      expect(
        deduplicator.shouldSuppress(
          key: key,
          source: 'fcm',
          now: baseTime.add(const Duration(seconds: 1)),
        ),
        isTrue,
      );
      // Nuevo simulacro 2s después
      expect(
        deduplicator.shouldSuppress(
          key: key,
          source: 'ws',
          now: baseTime.add(const Duration(seconds: 2)),
        ),
        isFalse,
      );
      expect(
        deduplicator.shouldSuppress(
          key: key,
          source: 'fcm',
          now: baseTime.add(const Duration(seconds: 3)),
        ),
        isTrue,
      );
    });

    test('permite otra fuente cuando expira la ventana (>6s)', () {
      final deduplicator = PushDeduplicator(window: const Duration(seconds: 6));
      final baseTime = DateTime(2026, 11, 19, 14, 0, 0);
      final key = PushDeduplicator.buildKey(
        type: 'PREREQUISITOS_REQUERIDOS',
        tramiteId: 'tram-303',
        message: 'Faltan documentos',
      );

      expect(deduplicator.shouldSuppress(key: key, source: 'fcm', now: baseTime), isFalse);
      expect(
        deduplicator.shouldSuppress(
          key: key,
          source: 'ws',
          now: baseTime.add(const Duration(seconds: 7)),
        ),
        isFalse,
      );
    });
  });
}
