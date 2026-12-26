import 'package:flutter/material.dart';
import '../theme/smartflow_theme.dart';

/// Chip unificado de estado para trámites y sincronización Offline-First.
class StatusBadge extends StatelessWidget {
  final String estado;
  final String? syncStatus;

  const StatusBadge({
    super.key,
    required this.estado,
    this.syncStatus,
  });

  static Color accentColorFor(String estado, {String? syncStatus}) {
    if (syncStatus == 'ERROR') {
      return SmartFlowColors.danger;
    }
    if (syncStatus == 'PENDING') {
      return SmartFlowColors.orangeAccent;
    }
    switch (estado.toUpperCase().trim()) {
      case 'COMPLETADO':
      case 'FINALIZADO':
        return SmartFlowColors.success;
      case 'CANCELADO':
      case 'RECHAZADO':
        return SmartFlowColors.danger;
      case 'INICIADO':
      case 'EN_PROGRESO':
      case 'EN PROCESO':
        return SmartFlowColors.bluePrimary;
      default:
        return SmartFlowColors.textSecondary;
    }
  }

  @override
  Widget build(BuildContext context) {
    final bool isErrorSync = syncStatus == 'ERROR';
    final bool isPendingSync = syncStatus == 'PENDING';
    String displayEstado = estado.toUpperCase().trim();
    if (displayEstado == 'INICIADO') {
      displayEstado = 'EN PROCESO';
    } else if (displayEstado == 'EN_PROGRESO') {
      displayEstado = 'EN PROGRESO';
    }

    Color bgColor;
    Color textColor;
    IconData icon;
    String label = displayEstado;

    if (isErrorSync) {
      bgColor = SmartFlowColors.dangerSoft;
      textColor = SmartFlowColors.danger;
      icon = Icons.sync_problem_rounded;
      label = 'ERROR SYNC';
    } else if (isPendingSync) {
      bgColor = SmartFlowColors.orangeSoft;
      textColor = SmartFlowColors.orangeAccent;
      icon = Icons.cloud_upload_outlined;
      label = 'PENDIENTE SYNC';
    } else {
      switch (estado.toUpperCase().trim()) {
        case 'COMPLETADO':
        case 'FINALIZADO':
          bgColor = SmartFlowColors.successSoft;
          textColor = SmartFlowColors.success;
          icon = Icons.check_circle_outline_rounded;
          break;
        case 'CANCELADO':
        case 'RECHAZADO':
          bgColor = SmartFlowColors.dangerSoft;
          textColor = SmartFlowColors.danger;
          icon = Icons.cancel_outlined;
          break;
        case 'INICIADO':
        case 'EN_PROGRESO':
        case 'EN PROCESO':
          bgColor = SmartFlowColors.blueSoft;
          textColor = SmartFlowColors.blueDark;
          icon = Icons.autorenew_rounded;
          break;
        default:
          bgColor = SmartFlowColors.surfaceAlt;
          textColor = SmartFlowColors.textSecondary;
          icon = Icons.info_outline_rounded;
      }
    }

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
      decoration: BoxDecoration(
        color: bgColor,
        borderRadius: BorderRadius.circular(999),
        border: Border.all(color: textColor.withValues(alpha: 0.22)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, size: 13, color: textColor),
          const SizedBox(width: 5),
          Text(
            label,
            style: TextStyle(
              fontSize: 11.5,
              fontWeight: FontWeight.w700,
              color: textColor,
              letterSpacing: 0.2,
            ),
          ),
        ],
      ),
    );
  }
}
