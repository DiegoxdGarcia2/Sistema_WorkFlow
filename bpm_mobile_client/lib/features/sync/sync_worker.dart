import 'dart:async';
import 'dart:convert';
import 'package:connectivity_plus/connectivity_plus.dart';
import 'package:dio/dio.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:hive_flutter/hive_flutter.dart';
import '../../core/models/tramite_model.dart';
import '../../core/models/sync_request_dto.dart';
import '../../core/network/network_provider.dart';

final syncWorkerProvider = Provider<SyncWorker>((ref) {
  final dio = ref.read(dioProvider);
  return SyncWorker(dio);
});

class SyncWorker {
  final Dio dio;
  StreamSubscription<List<ConnectivityResult>>? _connectivitySubscription;
  bool _isSyncing = false;
  bool _isPulling = false;

  SyncWorker(this.dio);

  void startListening() {
    _connectivitySubscription = Connectivity().onConnectivityChanged.listen((results) {
      final isOnline = results.contains(ConnectivityResult.wifi) ||
          results.contains(ConnectivityResult.mobile) ||
          results.contains(ConnectivityResult.ethernet);
      if (isOnline) {
        if (kDebugMode) {
          debugPrint('[SyncWorker] Red detectada. Intentando sincronización masiva...');
        }
        pushPendingTramites();
      }
    });
  }

  void stopListening() {
    _connectivitySubscription?.cancel();
  }

  Future<Response<dynamic>> _sendSyncOrDirect(Map<String, dynamic> dto) async {
    try {
      final response = await dio.post('/tramites/sync', data: [dto]);
      if (response.statusCode == 202 || response.statusCode == 200) {
        return response;
      }
    } on DioException catch (e) {
      final status = e.response?.statusCode;
      if (status != null && status >= 400 && status < 500) {
        rethrow;
      }
    }
    return dio.post('/tramites', data: dto);
  }

  Future<void> pushPendingTramites() async {
    if (_isSyncing) return;

    final box = Hive.box<TramiteModel>('tramites_box');
    final pendingTramites = box.values.where((t) => t.syncStatus == 'PENDING').toList();

    if (pendingTramites.isEmpty) {
      return;
    }

    _isSyncing = true;
    int consecutiveFailures = 0;
    bool anySynced = false;

    try {
      for (final tramite in pendingTramites) {
        bool synced = false;

        while (!synced && consecutiveFailures < 3) {
          try {
            final dto = SyncRequestDTO(
              politicaId: tramite.politicaId,
              usuarioId: tramite.usuarioId,
              clienteId: tramite.clienteId,
              documentoCliente: tramite.documentoCliente,
              clienteNombre: tramite.clienteNombre,
              offlineId: tramite.offlineId,
            ).toJson();

            final response = await _sendSyncOrDirect(dto);

            if (response.statusCode == 202 ||
                response.statusCode == 201 ||
                response.statusCode == 200) {
              tramite.syncStatus = 'SYNCED';
              await tramite.save();
              anySynced = true;
              synced = true;
              consecutiveFailures = 0;
            } else {
              throw DioException(
                requestOptions: response.requestOptions,
                response: response,
                type: DioExceptionType.badResponse,
              );
            }
          } on DioException catch (e) {
            if (_isNetworkOrServerError(e)) {
              consecutiveFailures++;
              if (consecutiveFailures >= 3) {
                break;
              }
              final delaySeconds = 2 * (1 << (consecutiveFailures - 1));
              await Future.delayed(Duration(seconds: delaySeconds));
            } else {
              debugPrint(
                '[SyncWorker] Error de validación (${e.response?.statusCode}) en ${tramite.offlineId}: ${e.message}',
              );
              synced = true;
            }
          } catch (e) {
            debugPrint('[SyncWorker] Error inesperado en ${tramite.offlineId}: $e');
            synced = true;
          }
        }

        if (consecutiveFailures >= 3) {
          break;
        }
      }
    } finally {
      _isSyncing = false;
    }

    if (anySynced) {
      await pullTramites();
    }
  }

  bool _isNetworkOrServerError(DioException e) {
    if (e.type == DioExceptionType.connectionTimeout ||
        e.type == DioExceptionType.sendTimeout ||
        e.type == DioExceptionType.receiveTimeout ||
        e.type == DioExceptionType.connectionError ||
        e.type == DioExceptionType.unknown) {
      return true;
    }
    if (e.type == DioExceptionType.badResponse) {
      final status = e.response?.statusCode;
      if (status != null && status >= 500) {
        return true;
      }
    }
    return false;
  }

  Future<void> pullTramites() async {
    if (_isPulling) return;
    _isPulling = true;

    try {
      final response = await dio.get('/tramites/mis-tramites');
      if (response.statusCode == 200 && response.data is List) {
        final List<dynamic> data = response.data as List<dynamic>;
        final box = Hive.box<TramiteModel>('tramites_box');

        // Preservar trámites pendientes locales offline
        final pendingTramites = box.values.where((t) => t.syncStatus == 'PENDING').toList();
        await box.clear();

        for (final pending in pendingTramites) {
          await box.add(pending);
        }

        final Set<String> processedIds = {};

        for (final item in data) {
          final t = item['tramite'];
          if (t == null) continue;

          final String id = (t['id'] ?? '').toString();
          if (id.isEmpty || processedIds.contains(id)) {
            continue;
          }
          processedIds.add(id);

          final rawCodigo = t['codigoSeguimiento']?.toString();
          final codigo = (rawCodigo != null && rawCodigo.isNotEmpty) ? rawCodigo : id;

          final model = TramiteModel(
            id: id,
            politicaId: (t['politicaNombre'] ?? t['politicaId'] ?? 'Trámite BPM').toString(),
            usuarioId: (t['clienteId'] ?? '').toString(),
            clienteId: (t['clienteId'] ?? '').toString(),
            tenantId: (t['tenantId'] ?? '').toString(),
            documentoCliente: (t['documentoCliente'] ?? '').toString(),
            clienteNombre: (t['clienteNombre'] ?? '').toString(),
            offlineId: id,
          )
            ..estado = (t['estado'] ?? 'INICIADO').toString()
            ..codigoSeguimiento = codigo
            ..syncStatus = 'SYNCED'
            ..iniciadoEn = t['iniciadoEn'] != null
                ? DateTime.tryParse(t['iniciadoEn'].toString()) ?? DateTime.now()
                : DateTime.now()
            ..finalizadoEn = t['finalizadoEn'] != null
                ? DateTime.tryParse(t['finalizadoEn'].toString())
                : null;

          await box.add(model);
        }
      }
    } on DioException catch (e) {
      debugPrint('[SyncWorker] Error al descargar trámites: ${e.message}');
    } finally {
      _isPulling = false;
    }
  }

  /// Descarga políticas activas del tenant y las cachea en Hive para modo Offline-First.
  Future<List<Map<String, dynamic>>> fetchAndCachePoliticas(String tenantId) async {
    final authBox = Hive.box('auth_box');

    if (tenantId.isNotEmpty) {
      try {
        final resp = await dio.get('/politicas/tenant/$tenantId/activas');
        if (resp.statusCode == 200 && resp.data is List) {
          final normalized = (resp.data as List)
              .whereType<Map>()
              .map((raw) {
                final m = Map<String, dynamic>.from(raw);
                return <String, dynamic>{
                  'id': (m['id'] ?? '').toString(),
                  'nombre': (m['nombre'] ?? 'Política sin nombre').toString(),
                  'descripcion': (m['descripcion'] ?? '').toString(),
                  'requisitosIniciales': List<String>.from(m['requisitosIniciales'] ?? const []),
                };
              })
              .where((p) => (p['id'] as String).isNotEmpty)
              .toList();

          if (normalized.isNotEmpty) {
            await authBox.put('cached_politicas', json.encode(normalized));
            return normalized;
          }
        }
      } catch (e) {
        debugPrint('[SyncWorker] Usando caché offline de políticas: $e');
      }
    }

    return getCachedPoliticas();
  }

  List<Map<String, dynamic>> getCachedPoliticas() {
    try {
      final authBox = Hive.box('auth_box');
      final raw = authBox.get('cached_politicas');
      if (raw is String && raw.isNotEmpty) {
        final decoded = json.decode(raw);
        if (decoded is List) {
          final list = decoded
              .whereType<Map>()
              .map((e) => Map<String, dynamic>.from(e))
              .toList();
          if (list.isNotEmpty) return list;
        }
      }
    } catch (_) {}

    return [
      {
        'id': 'Instalación de Medidor Eléctrico',
        'nombre': 'Instalación de Medidor Eléctrico',
        'descripcion': 'Solicitud estándar offline de nueva acometida o medidor.',
        'requisitosIniciales': <String>[],
      },
    ];
  }

  /// Resuelve el nombre amigable de una política a partir del caché local en Hive.
  String resolvePolicyDisplayName(String politicaIdOrName) {
    for (final p in getCachedPoliticas()) {
      if (p['id']?.toString() == politicaIdOrName) {
        final nombre = p['nombre']?.toString();
        if (nombre != null && nombre.isNotEmpty) return nombre;
      }
    }
    return politicaIdOrName;
  }
}
