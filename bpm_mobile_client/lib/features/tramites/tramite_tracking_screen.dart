import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:hive_flutter/hive_flutter.dart';
import 'package:timeline_tile/timeline_tile.dart';
import '../../core/models/tramite_model.dart';
import '../../core/network/network_provider.dart';
import '../../core/theme/smartflow_theme.dart';
import '../../core/widgets/status_badge.dart';
import '../sync/sync_worker.dart';
import 'prerequisitos_screen.dart';

class TrackingNode {
  final String title;
  final String description;
  final String? departamento;
  final String? ejecutadoPor;
  final String? notas;
  final DateTime? asignadoEn;
  final DateTime? completadoEn;
  final String estado;
  final bool isVirtualStart;
  final bool isVirtualEnd;
  final bool isTramiteFinalizado;

  TrackingNode({
    required this.title,
    required this.description,
    this.departamento,
    this.ejecutadoPor,
    this.notas,
    this.asignadoEn,
    this.completadoEn,
    this.estado = 'PENDIENTE',
    this.isVirtualStart = false,
    this.isVirtualEnd = false,
    this.isTramiteFinalizado = false,
  });

  PasoStatus get status {
    final e = estado.toUpperCase();
    if (e == 'COMPLETADA' || e == 'COMPLETADO' || e == 'APROBADA' || e == 'HECHO') {
      return PasoStatus.completado;
    }
    if (e == 'RECHAZADA' || e == 'RECHAZADO' || e == 'CANCELADA' || e == 'CANCELADO') {
      return PasoStatus.rechazado;
    }
    if (isTramiteFinalizado) {
      return PasoStatus.pendiente;
    }
    if (e == 'EN_PROGRESO' ||
        e == 'ASIGNADA' ||
        e == 'PENDIENTE_REVISION' ||
        e == 'INICIADO' ||
        (e == 'PENDIENTE' && !isVirtualEnd)) {
      return PasoStatus.activo;
    }
    return PasoStatus.pendiente;
  }
}

enum PasoStatus { completado, activo, pendiente, rechazado }

final trackingProvider =
    FutureProvider.family<List<TrackingNode>, TramiteModel>((ref, tramite) async {
  final dio = ref.read(dioProvider);

  if (tramite.syncStatus != 'SYNCED') {
    final isError = tramite.syncStatus == 'ERROR';
    return [
      TrackingNode(
        title: isError
            ? 'Error de Sincronización Offline'
            : 'Trámite Guardado Localmente (Offline)',
        description: isError
            ? 'Fallaron los reintentos hacia SmartFlow Cloud. Puedes reintentar desde la lista de trámites.'
            : 'Almacenado en Hive en espera de red para enviarse a SmartFlow Cloud.',
        estado: isError ? 'ERROR' : 'PENDIENTE',
        asignadoEn: tramite.iniciadoEn ?? DateTime.now(),
        isTramiteFinalizado: false,
      ),
    ];
  }

  final tramiteId = (tramite.id != null && tramite.id!.isNotEmpty)
      ? tramite.id!
      : (tramite.offlineId.isNotEmpty
          ? tramite.offlineId
          : (tramite.codigoSeguimiento ?? ''));

  final upperEstado = tramite.estado.toUpperCase();
  final isFinalized = upperEstado == 'COMPLETADO' || upperEstado == 'FINALIZADO';
  final isCancelled = upperEstado == 'CANCELADO';
  final isRejected = upperEstado == 'RECHAZADO';
  final isFinished = isFinalized || isCancelled || isRejected;

  try {
    final response = await dio.get('/tramites/$tramiteId/tracking');

    if (response.statusCode == 200 && response.data is Map) {
      final data = response.data as Map;
      final List<dynamic> timelineData = (data['timeline'] as List?) ?? [];

      final List<TrackingNode> nodesList = [
        TrackingNode(
          title: 'Inicio del Trámite',
          description: 'El trámite ha sido registrado e iniciado correctamente.',
          estado: 'COMPLETADO',
          asignadoEn: tramite.iniciadoEn,
          completadoEn: tramite.iniciadoEn,
          isVirtualStart: true,
          isTramiteFinalizado: isFinished,
        ),
      ];

      for (final paso in timelineData) {
        DateTime? asignado;
        DateTime? completado;
        if (paso['asignadoEn'] != null) {
          asignado = DateTime.tryParse(paso['asignadoEn'].toString());
        }
        if (paso['completadoEn'] != null) {
          completado = DateTime.tryParse(paso['completadoEn'].toString());
        }

        nodesList.add(
          TrackingNode(
            title: (paso['actividadNombre'] ?? 'Paso del Proceso').toString(),
            description: (paso['notas'] ??
                    _descriptionForEstado((paso['estado'] ?? '').toString()))
                .toString(),
            departamento: paso['calleNombre']?.toString(),
            ejecutadoPor: paso['ejecutadoPor']?.toString(),
            notas: paso['notas']?.toString(),
            estado: (paso['estado'] ?? 'PENDIENTE').toString(),
            asignadoEn: asignado,
            completadoEn: completado,
            isTramiteFinalizado: isFinished,
          ),
        );
      }

      String endTitle = 'Fin del Trámite';
      String endDesc = 'El trámite finalizará una vez se completen todos los pasos.';
      String endEstado = 'PENDIENTE';

      if (isFinalized) {
        endDesc = 'El trámite ha finalizado de manera exitosa.';
        endEstado = 'COMPLETADO';
      } else if (isCancelled) {
        endTitle = 'Trámite Cancelado';
        endDesc = 'El trámite fue cancelado.';
        endEstado = 'RECHAZADO';
      } else if (isRejected) {
        endTitle = 'Trámite Rechazado';
        endDesc = 'El trámite fue rechazado.';
        endEstado = 'RECHAZADO';
      }

      nodesList.add(
        TrackingNode(
          title: endTitle,
          description: endDesc,
          estado: endEstado,
          completadoEn: isFinished ? (tramite.finalizadoEn ?? DateTime.now()) : null,
          isVirtualEnd: true,
          isTramiteFinalizado: isFinished,
        ),
      );

      return nodesList;
    }
  } on DioException catch (e) {
    debugPrint('[Tracking] Error al cargar tracking: ${e.message}');
  }

  String endTitleFallback = 'Fin del Trámite';
  String endDescFallback =
      isFinalized ? 'Trámite finalizado.' : 'Pendiente de finalización.';
  String endEstadoFallback = isFinalized ? 'COMPLETADO' : 'PENDIENTE';
  if (isCancelled) {
    endTitleFallback = 'Trámite Cancelado';
    endDescFallback = 'El trámite fue cancelado.';
    endEstadoFallback = 'RECHAZADO';
  } else if (isRejected) {
    endTitleFallback = 'Trámite Rechazado';
    endDescFallback = 'El trámite fue rechazado.';
    endEstadoFallback = 'RECHAZADO';
  }

  return [
    TrackingNode(
      title: 'Inicio del Trámite',
      description: 'Trámite iniciado.',
      estado: 'COMPLETADO',
      asignadoEn: tramite.iniciadoEn,
      completadoEn: tramite.iniciadoEn,
      isVirtualStart: true,
      isTramiteFinalizado: isFinished,
    ),
    TrackingNode(
      title: tramite.politicaId,
      description: 'Estado actual: ${tramite.estado}',
      estado: tramite.estado,
      asignadoEn: tramite.iniciadoEn,
      isTramiteFinalizado: isFinished,
    ),
    TrackingNode(
      title: endTitleFallback,
      description: endDescFallback,
      estado: endEstadoFallback,
      completadoEn: isFinished ? (tramite.finalizadoEn ?? DateTime.now()) : null,
      isVirtualEnd: true,
      isTramiteFinalizado: isFinished,
    ),
  ];
});

String _descriptionForEstado(String estado) {
  switch (estado.toUpperCase()) {
    case 'COMPLETADA':
    case 'COMPLETADO':
    case 'APROBADA':
    case 'HECHO':
      return 'Paso completado exitosamente';
    case 'EN_PROGRESO':
      return 'En proceso de revisión';
    case 'ASIGNADA':
      return 'Asignado a un funcionario';
    case 'PENDIENTE':
    case 'SIN_ASIGNAR':
      return 'Pendiente de asignación';
    case 'PENDIENTE_REVISION':
      return 'Pendiente de revisión';
    case 'RECHAZADA':
    case 'RECHAZADO':
      return 'Este paso fue rechazado';
    default:
      return estado;
  }
}

class TramiteTrackingScreen extends ConsumerWidget {
  final TramiteModel tramite;

  const TramiteTrackingScreen({super.key, required this.tramite});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final syncWorker = ref.read(syncWorkerProvider);

    return ValueListenableBuilder<Box<TramiteModel>>(
      valueListenable: Hive.box<TramiteModel>('tramites_box').listenable(),
      builder: (context, box, _) {
        final currentTramite = box.values.firstWhere(
          (t) =>
              (tramite.id != null && tramite.id!.isNotEmpty && t.id == tramite.id) ||
              (tramite.codigoSeguimiento != null &&
                  t.codigoSeguimiento == tramite.codigoSeguimiento) ||
              (tramite.offlineId.isNotEmpty && t.offlineId == tramite.offlineId),
          orElse: () => tramite,
        );

        final trackingState = ref.watch(trackingProvider(currentTramite));
        final apiTramiteId =
            (currentTramite.id != null && currentTramite.id!.isNotEmpty)
                ? currentTramite.id!
                : currentTramite.offlineId;
        final displayCode = (currentTramite.codigoSeguimiento != null &&
                currentTramite.codigoSeguimiento!.isNotEmpty)
            ? currentTramite.codigoSeguimiento!
            : apiTramiteId;
        final isSynced = currentTramite.syncStatus == 'SYNCED';
        final policyName = syncWorker.resolvePolicyDisplayName(currentTramite.politicaId);

        void openDocs() {
          Navigator.push(
            context,
            MaterialPageRoute(
              builder: (_) => PrerequisitosScreen(
                tramiteId: apiTramiteId,
                tramiteCodigo: displayCode,
              ),
            ),
          );
        }

        return Scaffold(
          backgroundColor: SmartFlowColors.surface,
          appBar: AppBar(
            backgroundColor: SmartFlowColors.navy,
            title: const Text('Seguimiento del Trámite'),
            actions: [
              if (isSynced)
                IconButton(
                  icon: const Icon(Icons.folder_copy_outlined, color: Colors.white),
                  tooltip: 'Documentos y Requisitos (AWS S3)',
                  onPressed: openDocs,
                ),
              IconButton(
                icon: const Icon(Icons.refresh_rounded, color: Colors.white),
                tooltip: 'Actualizar',
                onPressed: () => ref.invalidate(trackingProvider(currentTramite)),
              ),
            ],
          ),
          body: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 720),
              child: trackingState.when(
                loading: () => const Center(
                  child: Column(
                    mainAxisAlignment: MainAxisAlignment.center,
                    children: [
                      CircularProgressIndicator(),
                      SizedBox(height: 14),
                      Text('Cargando trazabilidad...'),
                    ],
                  ),
                ),
                error: (err, _) => Center(
                  child: Padding(
                    padding: const EdgeInsets.all(24),
                    child: Column(
                      mainAxisAlignment: MainAxisAlignment.center,
                      children: [
                        const Icon(
                          Icons.error_outline_rounded,
                          size: 56,
                          color: SmartFlowColors.danger,
                        ),
                        const SizedBox(height: 14),
                        Text('Error al cargar: $err', textAlign: TextAlign.center),
                        const SizedBox(height: 16),
                        ElevatedButton.icon(
                          onPressed: () =>
                              ref.invalidate(trackingProvider(currentTramite)),
                          icon: const Icon(Icons.refresh_rounded),
                          label: const Text('Reintentar'),
                        ),
                      ],
                    ),
                  ),
                ),
                data: (nodes) {
                  final workflowNodes = nodes
                      .where((n) => !n.isVirtualStart && !n.isVirtualEnd)
                      .toList();
                  final doneCount = workflowNodes
                      .where((n) => n.status == PasoStatus.completado)
                      .length;
                  final progress = workflowNodes.isEmpty
                      ? 0.0
                      : (doneCount / workflowNodes.length).clamp(0.0, 1.0);

                  return Column(
                    children: [
                      Container(
                        width: double.infinity,
                        margin: const EdgeInsets.all(16),
                        padding: const EdgeInsets.all(18),
                        decoration: BoxDecoration(
                          color: Colors.white,
                          borderRadius: BorderRadius.circular(18),
                          border: Border.all(color: SmartFlowColors.border),
                        ),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              policyName,
                              style: Theme.of(context).textTheme.titleLarge,
                            ),
                            const SizedBox(height: 8),
                            Wrap(
                              spacing: 10,
                              runSpacing: 8,
                              crossAxisAlignment: WrapCrossAlignment.center,
                              children: [
                                StatusBadge(
                                  estado: currentTramite.estado,
                                  syncStatus: currentTramite.syncStatus,
                                ),
                                Text(
                                  '#$displayCode',
                                  style: const TextStyle(
                                    fontSize: 13,
                                    fontWeight: FontWeight.w600,
                                    color: SmartFlowColors.textSecondary,
                                  ),
                                ),
                              ],
                            ),
                            if (workflowNodes.isNotEmpty) ...[
                              const SizedBox(height: 14),
                              Row(
                                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                                children: [
                                  const Text(
                                    'Progreso del flujo',
                                    style: TextStyle(
                                      fontSize: 12.5,
                                      fontWeight: FontWeight.w600,
                                      color: SmartFlowColors.textSecondary,
                                    ),
                                  ),
                                  Text(
                                    '$doneCount de ${workflowNodes.length} pasos',
                                    style: const TextStyle(
                                      fontSize: 12.5,
                                      fontWeight: FontWeight.w700,
                                      color: SmartFlowColors.blueDark,
                                    ),
                                  ),
                                ],
                              ),
                              const SizedBox(height: 6),
                              ClipRRect(
                                borderRadius: BorderRadius.circular(6),
                                child: LinearProgressIndicator(
                                  value: progress,
                                  minHeight: 8,
                                  backgroundColor: SmartFlowColors.surfaceAlt,
                                  color: progress >= 1.0
                                      ? SmartFlowColors.success
                                      : SmartFlowColors.bluePrimary,
                                ),
                              ),
                            ],
                            if (isSynced) ...[
                              const SizedBox(height: 14),
                              SizedBox(
                                width: double.infinity,
                                child: ElevatedButton.icon(
                                  style: ElevatedButton.styleFrom(
                                    backgroundColor: SmartFlowColors.orangeAccent,
                                    foregroundColor: Colors.white,
                                  ),
                                  onPressed: openDocs,
                                  icon: const Icon(Icons.cloud_upload_outlined),
                                  label: const Text('Documentos y Requisitos (AWS S3)'),
                                ),
                              ),
                            ],
                          ],
                        ),
                      ),
                      Expanded(
                        child: Padding(
                          padding: const EdgeInsets.symmetric(horizontal: 18),
                          child: ListView.builder(
                            physics: const BouncingScrollPhysics(),
                            itemCount: nodes.length,
                            itemBuilder: (context, index) {
                              final node = nodes[index];
                              return TimelineTile(
                                isFirst: index == 0,
                                isLast: index == nodes.length - 1,
                                beforeLineStyle: LineStyle(
                                  color: index > 0 &&
                                          nodes[index - 1].status == PasoStatus.completado
                                      ? SmartFlowColors.success
                                      : SmartFlowColors.border,
                                  thickness: 3.5,
                                ),
                                afterLineStyle: LineStyle(
                                  color: node.status == PasoStatus.completado
                                      ? SmartFlowColors.success
                                      : SmartFlowColors.border,
                                  thickness: 3.5,
                                ),
                                indicatorStyle: IndicatorStyle(
                                  width: 38,
                                  height: 38,
                                  indicator: _buildIndicator(node),
                                ),
                                endChild: Padding(
                                  padding: const EdgeInsets.only(
                                    left: 14,
                                    bottom: 12,
                                    top: 4,
                                  ),
                                  child: _buildNodeCard(node),
                                ),
                              );
                            },
                          ),
                        ),
                      ),
                    ],
                  );
                },
              ),
            ),
          ),
        );
      },
    );
  }

  Widget _buildIndicator(TrackingNode node) {
    if (node.isVirtualStart) {
      return Container(
        decoration: BoxDecoration(
          shape: BoxShape.circle,
          color: SmartFlowColors.successSoft,
          border: Border.all(color: SmartFlowColors.success, width: 2.5),
        ),
        child: const Icon(
          Icons.play_arrow_rounded,
          color: SmartFlowColors.success,
          size: 22,
        ),
      );
    }
    if (node.isVirtualEnd) {
      final isFinalized = node.status == PasoStatus.completado;
      return Container(
        decoration: BoxDecoration(
          shape: BoxShape.circle,
          color: isFinalized ? SmartFlowColors.successSoft : SmartFlowColors.surfaceAlt,
          border: Border.all(
            color: isFinalized ? SmartFlowColors.success : SmartFlowColors.textMuted,
            width: 2.5,
          ),
        ),
        child: Icon(
          isFinalized ? Icons.emoji_events_rounded : Icons.flag_outlined,
          color: isFinalized ? SmartFlowColors.success : SmartFlowColors.textMuted,
          size: 20,
        ),
      );
    }

    switch (node.status) {
      case PasoStatus.completado:
        return Container(
          decoration: const BoxDecoration(
            shape: BoxShape.circle,
            color: SmartFlowColors.success,
          ),
          child: const Icon(Icons.check_rounded, color: Colors.white, size: 22),
        );
      case PasoStatus.rechazado:
        return Container(
          decoration: const BoxDecoration(
            shape: BoxShape.circle,
            color: SmartFlowColors.danger,
          ),
          child: const Icon(Icons.close_rounded, color: Colors.white, size: 22),
        );
      case PasoStatus.activo:
        return Container(
          decoration: BoxDecoration(
            shape: BoxShape.circle,
            color: SmartFlowColors.bluePrimary,
            border: Border.all(
              color: SmartFlowColors.bluePrimary.withValues(alpha: 0.35),
              width: 3.5,
            ),
          ),
          child: const Center(
            child: SizedBox(
              width: 14,
              height: 14,
              child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white),
            ),
          ),
        );
      case PasoStatus.pendiente:
        return Container(
          decoration: BoxDecoration(
            shape: BoxShape.circle,
            color: Colors.white,
            border: Border.all(color: SmartFlowColors.border, width: 2),
          ),
        );
    }
  }

  Widget _buildNodeCard(TrackingNode node) {
    Color bgColor;
    Color borderColor;
    Color titleColor;
    Color descColor;

    if (node.isVirtualStart) {
      bgColor = SmartFlowColors.successSoft;
      borderColor = SmartFlowColors.success.withValues(alpha: 0.25);
      titleColor = SmartFlowColors.navy;
      descColor = SmartFlowColors.success;
    } else if (node.isVirtualEnd) {
      final isFinalized = node.status == PasoStatus.completado;
      bgColor = isFinalized ? SmartFlowColors.successSoft : SmartFlowColors.surface;
      borderColor = isFinalized
          ? SmartFlowColors.success.withValues(alpha: 0.25)
          : SmartFlowColors.border;
      titleColor = isFinalized ? SmartFlowColors.navy : SmartFlowColors.textSecondary;
      descColor = isFinalized ? SmartFlowColors.success : SmartFlowColors.textMuted;
    } else {
      switch (node.status) {
        case PasoStatus.completado:
          bgColor = Colors.white;
          borderColor = SmartFlowColors.border;
          titleColor = SmartFlowColors.navy;
          descColor = SmartFlowColors.textSecondary;
          break;
        case PasoStatus.rechazado:
          bgColor = SmartFlowColors.dangerSoft;
          borderColor = SmartFlowColors.danger.withValues(alpha: 0.3);
          titleColor = SmartFlowColors.danger;
          descColor = SmartFlowColors.danger;
          break;
        case PasoStatus.activo:
          bgColor = SmartFlowColors.blueSoft;
          borderColor = SmartFlowColors.bluePrimary.withValues(alpha: 0.35);
          titleColor = SmartFlowColors.blueDark;
          descColor = SmartFlowColors.textPrimary;
          break;
        case PasoStatus.pendiente:
          bgColor = SmartFlowColors.surface.withValues(alpha: 0.85);
          borderColor = SmartFlowColors.border;
          titleColor = SmartFlowColors.textMuted;
          descColor = SmartFlowColors.textMuted;
          break;
      }
    }

    return Container(
      padding: const EdgeInsets.all(15),
      decoration: BoxDecoration(
        color: bgColor,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: borderColor),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: Text(
                  node.title,
                  style: TextStyle(
                    fontSize: 15,
                    fontWeight: FontWeight.w700,
                    color: titleColor,
                  ),
                ),
              ),
              if (node.status == PasoStatus.completado &&
                  !node.isVirtualStart &&
                  !node.isVirtualEnd)
                const Icon(
                  Icons.check_circle_rounded,
                  color: SmartFlowColors.success,
                  size: 18,
                ),
              if (node.status == PasoStatus.activo &&
                  !node.isVirtualStart &&
                  !node.isVirtualEnd)
                const Icon(
                  Icons.pending_rounded,
                  color: SmartFlowColors.bluePrimary,
                  size: 18,
                ),
            ],
          ),
          const SizedBox(height: 5),
          Text(
            node.description,
            style: TextStyle(fontSize: 13.5, color: descColor, height: 1.35),
          ),
          if (!node.isVirtualStart && !node.isVirtualEnd) ...[
            if (node.departamento != null || node.ejecutadoPor != null)
              const SizedBox(height: 10),
            if (node.departamento != null)
              Padding(
                padding: const EdgeInsets.only(bottom: 4),
                child: Row(
                  children: [
                    Icon(
                      Icons.business_rounded,
                      size: 13,
                      color: titleColor.withValues(alpha: 0.6),
                    ),
                    const SizedBox(width: 6),
                    Expanded(
                      child: Text(
                        node.departamento!,
                        style: TextStyle(
                          fontSize: 12,
                          color: titleColor.withValues(alpha: 0.78),
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            if (node.ejecutadoPor != null)
              Padding(
                padding: const EdgeInsets.only(bottom: 4),
                child: Row(
                  children: [
                    Icon(
                      Icons.person_rounded,
                      size: 13,
                      color: titleColor.withValues(alpha: 0.6),
                    ),
                    const SizedBox(width: 6),
                    Expanded(
                      child: Text(
                        node.ejecutadoPor!,
                        style: TextStyle(
                          fontSize: 12,
                          color: titleColor.withValues(alpha: 0.78),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
          ],
          if (node.completadoEn != null) ...[
            const SizedBox(height: 8),
            Row(
              children: [
                const Icon(
                  Icons.check_circle_outline_rounded,
                  size: 13,
                  color: SmartFlowColors.success,
                ),
                const SizedBox(width: 6),
                Text(
                  node.isVirtualStart
                      ? 'Iniciado: ${_formatDate(node.completadoEn!)}'
                      : node.isVirtualEnd
                          ? 'Finalizado: ${_formatDate(node.completadoEn!)}'
                          : 'Completado: ${_formatDate(node.completadoEn!)}',
                  style: const TextStyle(
                    fontSize: 11.5,
                    color: SmartFlowColors.success,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ],
            ),
          ] else if (node.asignadoEn != null && node.status == PasoStatus.activo) ...[
            const SizedBox(height: 8),
            Row(
              children: [
                const Icon(
                  Icons.access_time_rounded,
                  size: 13,
                  color: SmartFlowColors.bluePrimary,
                ),
                const SizedBox(width: 6),
                Text(
                  'Asignado: ${_formatDate(node.asignadoEn!)}',
                  style: const TextStyle(
                    fontSize: 11.5,
                    color: SmartFlowColors.bluePrimary,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ],
            ),
          ],
          if (node.notas != null &&
              node.notas!.isNotEmpty &&
              !node.isVirtualStart &&
              !node.isVirtualEnd) ...[
            const SizedBox(height: 8),
            Container(
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                color: node.status == PasoStatus.activo
                    ? Colors.white
                    : SmartFlowColors.surface,
                borderRadius: BorderRadius.circular(10),
                border: Border.all(color: SmartFlowColors.border),
              ),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Icon(
                    Icons.notes_rounded,
                    size: 13,
                    color: titleColor.withValues(alpha: 0.6),
                  ),
                  const SizedBox(width: 6),
                  Expanded(
                    child: Text(
                      node.notas!,
                      style: TextStyle(
                        fontSize: 12,
                        color: titleColor.withValues(alpha: 0.82),
                        fontStyle: FontStyle.italic,
                      ),
                    ),
                  ),
                ],
              ),
            ),
          ],
        ],
      ),
    );
  }
}

String _formatDate(DateTime date) {
  return '${date.day.toString().padLeft(2, '0')}/${date.month.toString().padLeft(2, '0')}/${date.year} ${date.hour.toString().padLeft(2, '0')}:${date.minute.toString().padLeft(2, '0')}';
}
