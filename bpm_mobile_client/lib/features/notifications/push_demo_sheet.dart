import 'package:dio/dio.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:hive_flutter/hive_flutter.dart';
import '../../core/models/tramite_model.dart';
import '../../core/network/network_provider.dart';
import '../../core/theme/smartflow_theme.dart';
import '../tramites/prerequisitos_screen.dart';
import '../tramites/tramite_tracking_screen.dart';
import 'fcm_service.dart';
import 'native_push_service.dart';
import 'notification_overlay_service.dart';
import 'websocket_notification_service.dart';

/// Modal interactivo para demostrar y verificar Notificaciones Push (FCM + WebSocket Cloud Run).
class PushDemoSheet extends ConsumerStatefulWidget {
  const PushDemoSheet({super.key});

  @override
  ConsumerState<PushDemoSheet> createState() => _PushDemoSheetState();
}

class _PushDemoSheetState extends ConsumerState<PushDemoSheet> {
  static const List<Map<String, String>> _scenarios = [
    {
      'type': 'TRAMITE_PASO_ACTUALIZADO',
      'label': 'Trámite Avanzado',
      'title': 'Trámite Avanzado · SmartFlow',
      'message':
          'Tu trámite avanzó a Inspección Técnica en Campo y fue asignado a un funcionario.',
    },
    {
      'type': 'PREREQUISITOS_REQUERIDOS',
      'label': 'Documentos Requeridos',
      'title': 'Documentos Requeridos · AWS S3',
      'message':
          'Se requiere adjuntar fotografía del punto de suministro y CI vigente en AWS S3.',
    },
    {
      'type': 'TRAMITE_COMPLETADO',
      'label': '¡Trámite Completado!',
      'title': '¡Trámite Completado!',
      'message':
          'Tu solicitud fue aprobada y sellada con verificación criptográfica SHA-256.',
    },
  ];

  int _selectedScenario = 0;
  bool _sending = false;
  String? _fcmTokenPreview;
  String? _statusNote;

  @override
  void initState() {
    super.initState();
    _loadTokenStatus();
  }

  Future<void> _loadTokenStatus() async {
    final token = await ref.read(fcmServiceProvider).getCurrentToken();
    if (mounted) {
      setState(() => _fcmTokenPreview = token);
    }
  }

  String _resolveUserId() {
    final profileId = ref.read(userProfileProvider)?.id;
    if (profileId != null && profileId.isNotEmpty) return profileId;
    try {
      final token = Hive.box('auth_box').get('token') as String?;
      final fromJwt = decodeJwtClaims(token)?['id']?.toString();
      if (fromJwt != null && fromJwt.isNotEmpty) return fromJwt;
    } catch (_) {}
    return '';
  }

  TramiteModel? _pickSampleTramite() {
    try {
      final box = Hive.box<TramiteModel>('tramites_box');
      if (box.values.isEmpty) return null;
      return box.values.firstWhere(
        (t) => t.syncStatus != 'PENDING',
        orElse: () => box.values.first,
      );
    } catch (_) {
      return null;
    }
  }

  Future<void> _triggerLocalFallbackBanner(Map<String, String> sc, TramiteModel? sample) async {
    final tid = sample != null
        ? ((sample.id != null && sample.id!.isNotEmpty) ? sample.id! : sample.offlineId)
        : 'demo-push';
    final item = NotificationItem(
      id: tid,
      title: sc['title']!,
      message: sc['message']!,
      type: sc['type']!,
      timestamp: DateTime.now(),
      isRead: false,
    );
    ref.read(notificationListProvider.notifier).addNotification(item);

    final shownNative = !kIsWeb &&
        await NativePushService.showSystemNotification(
          title: sc['title']!,
          body: sc['message']!,
          type: sc['type']!,
          tramiteId: tid,
        );

    if (!shownNative) {
      NotificationOverlayService.showNotification(
        title: sc['title']!,
        message: sc['message']!,
        type: sc['type']!,
        onTap: () {
          if (!mounted || sample == null) return;
          if (sc['type'] == 'PREREQUISITOS_REQUERIDOS') {
            Navigator.of(context).push(
              MaterialPageRoute(
                builder: (_) => PrerequisitosScreen(
                  tramiteId: tid,
                  tramiteCodigo: sample.codigoSeguimiento ?? tid,
                ),
              ),
            );
          } else {
            Navigator.of(context).push(
              MaterialPageRoute(
                builder: (_) => TramiteTrackingScreen(tramite: sample),
              ),
            );
          }
        },
      );
    }
  }

  Future<void> _dispatchPush({required int delaySeconds}) async {
    final sc = _scenarios[_selectedScenario];
    final sample = _pickSampleTramite();
    final tramiteId = sample != null
        ? ((sample.id != null && sample.id!.isNotEmpty) ? sample.id! : sample.offlineId)
        : '';
    final userId = _resolveUserId();

    setState(() {
      _sending = true;
      _statusNote = null;
    });

    if (userId.isEmpty) {
      if (delaySeconds == 0) {
        await _triggerLocalFallbackBanner(sc, sample);
      }
      if (!mounted) return;
      setState(() {
        _sending = false;
        _statusNote = 'Simulacro local ejecutado (sesión sin ID de usuario).';
      });
      return;
    }

    try {
      // Asegurar conexión STOMP y token FCM registrado antes de enviar
      ref.read(websocketNotificationServiceProvider).connect();
      if (!kIsWeb) {
        await ref.read(fcmServiceProvider).registerTokenOnBackend();
      }

      final dio = ref.read(dioProvider);
      final resp = await dio.post(
        '/usuarios/$userId/test-push',
        data: {
          'type': sc['type'],
          'title': sc['title'],
          'message': sc['message'],
          'tramiteId': tramiteId,
          'delaySeconds': delaySeconds,
        },
      );

      if (!mounted) return;
      final data = resp.data is Map
          ? Map<String, dynamic>.from(resp.data as Map)
          : <String, dynamic>{};
      final bool wsSent = data['websocketSent'] == true;
      final bool fcmSent = data['fcmSent'] == true;
      final bool scheduled = data['scheduled'] == true;
      final bool isWsConnected = ref.read(websocketConnectionStatusProvider);

      if (delaySeconds == 0 && !isWsConnected && !fcmSent) {
        // Si no hay socket ni FCM real, disparar notificación nativa local de inmediato
        await _triggerLocalFallbackBanner(sc, sample);
      }

      if (!mounted) return;
      if (scheduled) {
        Navigator.pop(context);
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(
              'Push programado en ${delaySeconds}s desde Cloud Run. Llegará como notificación nativa del dispositivo estés dentro o fuera de la app.',
            ),
            backgroundColor: SmartFlowColors.blueDark,
            behavior: SnackBarBehavior.floating,
            duration: const Duration(seconds: 6),
          ),
        );
      } else {
        final channels = <String>[
          if (wsSent) 'WebSocket Cloud Run',
          if (fcmSent) 'Firebase FCM',
        ];
        final summary = channels.isNotEmpty
            ? 'Enviado en vivo por: ${channels.join(" + ")}'
            : 'Simulacro visual entregado';
        Navigator.pop(context);
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(summary),
            backgroundColor: SmartFlowColors.success,
            behavior: SnackBarBehavior.floating,
          ),
        );
      }
    } on DioException catch (e) {
      if (delaySeconds == 0) {
        await _triggerLocalFallbackBanner(sc, sample);
      }
      if (mounted) {
        setState(() {
          _sending = false;
          _statusNote =
              'Se disparó notificación local (Cloud Run respondió: ${e.response?.statusCode ?? e.message}).';
        });
      }
    } finally {
      if (mounted) {
        setState(() => _sending = false);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final isWsConnected = ref.watch(websocketConnectionStatusProvider);
    final hasFcmToken = _fcmTokenPreview != null && _fcmTokenPreview!.isNotEmpty;

    return Container(
      decoration: const BoxDecoration(
        color: Colors.white,
        borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
      ),
      child: SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.fromLTRB(20, 16, 20, 24),
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 560),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Center(
                    child: Container(
                      width: 44,
                      height: 4,
                      decoration: BoxDecoration(
                        color: SmartFlowColors.border,
                        borderRadius: BorderRadius.circular(2),
                      ),
                    ),
                  ),
                  const SizedBox(height: 16),
                  Row(
                    children: [
                      Container(
                        padding: const EdgeInsets.all(10),
                        decoration: BoxDecoration(
                          color: SmartFlowColors.orangeSoft,
                          borderRadius: BorderRadius.circular(12),
                        ),
                        child: const Icon(
                          Icons.notifications_active_rounded,
                          color: SmartFlowColors.orangeAccent,
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              'Simulacro de Notificación Push',
                              style: Theme.of(context).textTheme.titleLarge,
                            ),
                            Text(
                              'Dispara una alerta real desde Cloud Run (WebSocket + Firebase FCM).',
                              style: Theme.of(context).textTheme.bodySmall,
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 14),
                  Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    children: [
                      Chip(
                        avatar: Icon(
                          isWsConnected ? Icons.wifi_rounded : Icons.wifi_off_rounded,
                          size: 16,
                          color: isWsConnected
                              ? SmartFlowColors.success
                              : SmartFlowColors.warning,
                        ),
                        label: Text(
                          isWsConnected ? 'WebSocket STOMP Conectado' : 'WebSocket Reconectando',
                          style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w600),
                        ),
                        backgroundColor: isWsConnected
                            ? SmartFlowColors.successSoft
                            : SmartFlowColors.warningSoft,
                        side: BorderSide.none,
                      ),
                      Chip(
                        avatar: Icon(
                          kIsWeb
                              ? Icons.language_rounded
                              : (hasFcmToken
                                  ? Icons.phone_android_rounded
                                  : Icons.notifications_paused_outlined),
                          size: 16,
                          color: kIsWeb
                              ? SmartFlowColors.bluePrimary
                              : (hasFcmToken
                                  ? SmartFlowColors.success
                                  : SmartFlowColors.textSecondary),
                        ),
                        label: Text(
                          kIsWeb
                              ? 'Modo Web Preview (WS en Vivo)'
                              : (hasFcmToken ? 'FCM Android Listo' : 'Registrando token FCM'),
                          style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w600),
                        ),
                        backgroundColor: SmartFlowColors.blueSoft,
                        side: BorderSide.none,
                      ),
                    ],
                  ),
                  const SizedBox(height: 16),
                  const Text(
                    'Elige el escenario de demostración:',
                    style: TextStyle(
                      fontSize: 13.5,
                      fontWeight: FontWeight.w700,
                      color: SmartFlowColors.navy,
                    ),
                  ),
                  const SizedBox(height: 10),
                  ...List.generate(_scenarios.length, (idx) {
                    final sc = _scenarios[idx];
                    final selected = _selectedScenario == idx;
                    return Padding(
                      padding: const EdgeInsets.only(bottom: 8),
                      child: InkWell(
                        borderRadius: BorderRadius.circular(14),
                        onTap: () => setState(() => _selectedScenario = idx),
                        child: Container(
                          padding: const EdgeInsets.all(12),
                          decoration: BoxDecoration(
                            color: selected
                                ? SmartFlowColors.blueSoft
                                : SmartFlowColors.surface,
                            borderRadius: BorderRadius.circular(14),
                            border: Border.all(
                              color: selected
                                  ? SmartFlowColors.bluePrimary
                                  : SmartFlowColors.border,
                              width: selected ? 1.6 : 1,
                            ),
                          ),
                          child: Row(
                            children: [
                              Icon(
                                selected
                                    ? Icons.radio_button_checked_rounded
                                    : Icons.radio_button_off_rounded,
                                color: selected
                                    ? SmartFlowColors.bluePrimary
                                    : SmartFlowColors.textMuted,
                              ),
                              const SizedBox(width: 10),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(
                                      sc['label']!,
                                      style: const TextStyle(
                                        fontWeight: FontWeight.w700,
                                        fontSize: 14,
                                        color: SmartFlowColors.navy,
                                      ),
                                    ),
                                    Text(
                                      sc['message']!,
                                      style: const TextStyle(
                                        fontSize: 12,
                                        color: SmartFlowColors.textSecondary,
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                    );
                  }),
                  if (_statusNote != null) ...[
                    const SizedBox(height: 6),
                    Text(
                      _statusNote!,
                      style: const TextStyle(
                        fontSize: 12,
                        color: SmartFlowColors.warning,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ],
                  const SizedBox(height: 14),
                  ElevatedButton.icon(
                    style: ElevatedButton.styleFrom(
                      backgroundColor: SmartFlowColors.orangeAccent,
                      foregroundColor: Colors.white,
                    ),
                    onPressed: _sending ? null : () => _dispatchPush(delaySeconds: 0),
                    icon: _sending
                        ? const SizedBox(
                            width: 18,
                            height: 18,
                            child: CircularProgressIndicator(
                              strokeWidth: 2,
                              color: Colors.white,
                            ),
                          )
                        : const Icon(Icons.notifications_active_rounded),
                    label: Text(_sending ? 'Enviando...' : 'Enviar Push al Dispositivo Ahora'),
                  ),
                  const SizedBox(height: 10),
                  OutlinedButton.icon(
                    onPressed: _sending ? null : () => _dispatchPush(delaySeconds: 5),
                    icon: const Icon(Icons.timer_outlined, color: SmartFlowColors.blueDark),
                    label: const Text(
                      'Programar Push en 5s (Con o sin minimizar)',
                      style: TextStyle(color: SmartFlowColors.blueDark),
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}
