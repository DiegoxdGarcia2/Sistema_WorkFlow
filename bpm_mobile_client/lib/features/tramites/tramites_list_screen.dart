import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:hive_flutter/hive_flutter.dart';
import '../../core/models/tramite_model.dart';
import '../../core/network/app_config.dart';
import '../../core/network/network_provider.dart';
import '../../core/theme/smartflow_theme.dart';
import '../../core/widgets/smartflow_logo.dart';
import '../../core/widgets/status_badge.dart';
import '../assistant/assistant_bottom_sheet.dart';
import '../auth/login_screen.dart';
import '../notifications/fcm_service.dart';
import '../notifications/push_demo_sheet.dart';
import '../notifications/websocket_notification_service.dart';
import '../sync/sync_worker.dart';
import 'new_tramite_sheet.dart';
import 'prerequisitos_screen.dart';
import 'tramite_tracking_screen.dart';

class TramitesListScreen extends ConsumerStatefulWidget {
  const TramitesListScreen({super.key});

  @override
  ConsumerState<TramitesListScreen> createState() => _TramitesListScreenState();
}

class _TramitesListScreenState extends ConsumerState<TramitesListScreen> {
  final TextEditingController _searchController = TextEditingController();
  String _searchQuery = '';

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      ref.read(websocketNotificationServiceProvider).connect();
      ref.read(fcmServiceProvider).registerTokenOnBackend();
      final sync = ref.read(syncWorkerProvider);
      sync.pullTramites();
      final tenantId = ref.read(userProfileProvider)?.tenantId ?? '';
      if (tenantId.isNotEmpty) {
        sync.fetchAndCachePoliticas(tenantId);
      }
    });
  }

  @override
  void dispose() {
    _searchController.dispose();
    super.dispose();
  }

  void _handleLogout() {
    showDialog(
      context: context,
      builder: (dialogCtx) => AlertDialog(
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(18)),
        title: const Text('Cerrar Sesión'),
        content: const Text('¿Estás seguro de cerrar sesión en SmartFlow BPM?'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dialogCtx),
            child: const Text('Cancelar'),
          ),
          ElevatedButton(
            style: ElevatedButton.styleFrom(
              backgroundColor: SmartFlowColors.danger,
              foregroundColor: Colors.white,
            ),
            onPressed: () async {
              Navigator.pop(dialogCtx);

              ref.read(websocketNotificationServiceProvider).disconnect();
              ref.read(syncWorkerProvider).stopListening();

              ref.read(authTokenProvider.notifier).setToken(null);
              ref.read(clientIdProvider.notifier).setClientId(null);
              ref.read(userProfileProvider.notifier).setProfile(null);

              final box = Hive.box<TramiteModel>('tramites_box');
              await box.clear();

              try {
                final authBox = Hive.box('auth_box');
                await authBox.clear();
              } catch (_) {}

              if (mounted) {
                Navigator.of(context).pushAndRemoveUntil(
                  MaterialPageRoute(builder: (_) => const LoginScreen()),
                  (route) => false,
                );
              }
            },
            child: const Text('Cerrar Sesión'),
          ),
        ],
      ),
    );
  }

  void _showProfile() {
    final profile = ref.read(userProfileProvider);
    final box = Hive.box<TramiteModel>('tramites_box');
    final all = box.values.toList();
    final pendingCount = all.where((t) => t.syncStatus == 'PENDING').length;
    final syncedCount = all.length - pendingCount;

    showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      backgroundColor: Colors.white,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
      ),
      builder: (sheetCtx) => SafeArea(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Container(
                width: 42,
                height: 4,
                margin: const EdgeInsets.only(bottom: 20),
                decoration: BoxDecoration(
                  color: SmartFlowColors.border,
                  borderRadius: BorderRadius.circular(2),
                ),
              ),
              CircleAvatar(
                radius: 36,
                backgroundColor: SmartFlowColors.navy,
                child: Text(
                  profile?.initials ?? 'SF',
                  style: const TextStyle(
                    color: Colors.white,
                    fontSize: 22,
                    fontWeight: FontWeight.w800,
                  ),
                ),
              ),
              const SizedBox(height: 14),
              Text(
                profile?.fullName ?? 'Cliente SmartFlow',
                textAlign: TextAlign.center,
                style: Theme.of(context).textTheme.titleLarge,
              ),
              const SizedBox(height: 4),
              Text(
                profile?.email.isNotEmpty == true
                    ? profile!.email
                    : 'Sesión activa verificada',
                style: Theme.of(context).textTheme.bodyMedium,
              ),
              const SizedBox(height: 12),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                alignment: WrapAlignment.center,
                children: [
                  Chip(
                    avatar: const Icon(Icons.verified_user_outlined, size: 16),
                    label: Text(profile?.rol ?? 'CLIENTE'),
                    backgroundColor: SmartFlowColors.blueSoft,
                    side: BorderSide.none,
                  ),
                  Chip(
                    avatar: const Icon(Icons.business_outlined, size: 16),
                    label: Text(
                      profile?.tenantNombre.isNotEmpty == true
                          ? profile!.tenantNombre
                          : 'SmartFlow BPM',
                    ),
                    backgroundColor: SmartFlowColors.surfaceAlt,
                    side: BorderSide.none,
                  ),
                ],
              ),
              const SizedBox(height: 16),
              Container(
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: SmartFlowColors.surface,
                  borderRadius: BorderRadius.circular(14),
                  border: Border.all(color: SmartFlowColors.border),
                ),
                child: Column(
                  children: [
                    _profileRow(
                      'Entorno activo',
                      AppConfig.useProd ? 'Cloud Run · Producción' : 'Desarrollo Local',
                    ),
                    const Divider(height: 16),
                    _profileRow('Trámites sincronizados', '$syncedCount'),
                    const Divider(height: 16),
                    _profileRow('En cola offline (Hive)', '$pendingCount pendientes'),
                  ],
                ),
              ),
              const SizedBox(height: 16),
              SizedBox(
                width: double.infinity,
                child: ElevatedButton.icon(
                  style: ElevatedButton.styleFrom(
                    backgroundColor: SmartFlowColors.orangeAccent,
                    foregroundColor: Colors.white,
                  ),
                  icon: const Icon(Icons.notifications_active_rounded),
                  label: const Text('Simular Notificación Push'),
                  onPressed: () {
                    Navigator.pop(sheetCtx);
                    _openPushDemo();
                  },
                ),
              ),
              const SizedBox(height: 10),
              SizedBox(
                width: double.infinity,
                child: OutlinedButton.icon(
                  icon: const Icon(Icons.logout_rounded, color: SmartFlowColors.danger),
                  label: const Text(
                    'Cerrar Sesión',
                    style: TextStyle(color: SmartFlowColors.danger),
                  ),
                  style: OutlinedButton.styleFrom(
                    side: const BorderSide(color: SmartFlowColors.danger),
                  ),
                  onPressed: () {
                    Navigator.pop(sheetCtx);
                    _handleLogout();
                  },
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _profileRow(String label, String value) {
    return Row(
      mainAxisAlignment: MainAxisAlignment.spaceBetween,
      children: [
        Text(label, style: const TextStyle(fontSize: 13, color: SmartFlowColors.textSecondary)),
        Flexible(
          child: Text(
            value,
            textAlign: TextAlign.end,
            style: const TextStyle(
              fontSize: 13,
              fontWeight: FontWeight.w700,
              color: SmartFlowColors.textPrimary,
            ),
          ),
        ),
      ],
    );
  }

  void _showNotifications() {
    showModalBottomSheet(
      context: context,
      backgroundColor: Colors.white,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
      ),
      builder: (_) => Consumer(
        builder: (ctx, innerRef, _) {
          final notifications = innerRef.watch(notificationListProvider);
          return Padding(
            padding: const EdgeInsets.all(24),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    const Expanded(
                      child: Text(
                        'Notificaciones en Tiempo Real',
                        style: TextStyle(
                          fontSize: 18,
                          fontWeight: FontWeight.w700,
                          color: SmartFlowColors.navy,
                        ),
                      ),
                    ),
                    if (notifications.isNotEmpty)
                      TextButton(
                        onPressed: () =>
                            innerRef.read(notificationListProvider.notifier).clear(),
                        child: const Text(
                          'Limpiar todo',
                          style: TextStyle(color: SmartFlowColors.danger),
                        ),
                      ),
                    IconButton(
                      icon: const Icon(
                        Icons.notification_add_outlined,
                        color: SmartFlowColors.orangeAccent,
                      ),
                      tooltip: 'Simular Push',
                      onPressed: () {
                        Navigator.pop(ctx);
                        _openPushDemo();
                      },
                    ),
                  ],
                ),
                const SizedBox(height: 14),
                if (notifications.isEmpty)
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 36),
                    child: Center(
                      child: Column(
                        children: [
                          const Icon(
                            Icons.notifications_none_rounded,
                            size: 56,
                            color: SmartFlowColors.textMuted,
                          ),
                          const SizedBox(height: 10),
                          Text(
                            'No tienes notificaciones recientes.',
                            style: Theme.of(context).textTheme.bodyMedium,
                          ),
                        ],
                      ),
                    ),
                  )
                else
                  Flexible(
                    child: ListView.builder(
                      shrinkWrap: true,
                      itemCount: notifications.length,
                      itemBuilder: (context, index) {
                        final n = notifications[index];
                        final isUnread = !n.isRead;
                        final timeStr =
                            '${n.timestamp.hour.toString().padLeft(2, '0')}:${n.timestamp.minute.toString().padLeft(2, '0')}';

                        IconData icon = Icons.info_outline_rounded;
                        Color iconColor = SmartFlowColors.bluePrimary;
                        if (n.type.toUpperCase() == 'TRAMITE_COMPLETADO') {
                          icon = Icons.check_circle_outline_rounded;
                          iconColor = SmartFlowColors.success;
                        } else if (n.type.toUpperCase() == 'TRAMITE_CANCELADO') {
                          icon = Icons.error_outline_rounded;
                          iconColor = SmartFlowColors.danger;
                        }

                        return Container(
                          margin: const EdgeInsets.only(bottom: 10),
                          decoration: BoxDecoration(
                            color: isUnread
                                ? SmartFlowColors.blueSoft
                                : SmartFlowColors.surface,
                            borderRadius: BorderRadius.circular(14),
                            border: Border.all(
                              color: isUnread
                                  ? SmartFlowColors.bluePrimary.withValues(alpha: 0.35)
                                  : SmartFlowColors.border,
                            ),
                          ),
                          child: InkWell(
                            borderRadius: BorderRadius.circular(14),
                            onTap: () {
                              innerRef.read(notificationListProvider.notifier).markAsRead(n.id);
                              Navigator.pop(ctx);
                              final box = Hive.box<TramiteModel>('tramites_box');
                              final tramite = box.values.firstWhere(
                                (t) =>
                                    t.codigoSeguimiento == n.id ||
                                    t.offlineId == n.id ||
                                    t.id == n.id,
                                orElse: () => TramiteModel(
                                  id: n.id,
                                  politicaId: 'Trámite SmartFlow',
                                  tenantId: '',
                                  clienteId: '',
                                  documentoCliente: '',
                                  clienteNombre: '',
                                  offlineId: n.id,
                                  usuarioId: '',
                                  estado: 'EN_PROGRESO',
                                  syncStatus: 'SYNCED',
                                ),
                              );
                              Navigator.push(
                                context,
                                MaterialPageRoute(
                                  builder: (_) => TramiteTrackingScreen(tramite: tramite),
                                ),
                              );
                            },
                            child: Padding(
                              padding: const EdgeInsets.all(12),
                              child: Row(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Icon(icon, color: iconColor, size: 22),
                                  const SizedBox(width: 12),
                                  Expanded(
                                    child: Column(
                                      crossAxisAlignment: CrossAxisAlignment.start,
                                      children: [
                                        Row(
                                          mainAxisAlignment:
                                              MainAxisAlignment.spaceBetween,
                                          children: [
                                            Expanded(
                                              child: Text(
                                                n.title,
                                                style: TextStyle(
                                                  fontWeight: FontWeight.w700,
                                                  fontSize: 14,
                                                  color: isUnread
                                                      ? SmartFlowColors.blueDark
                                                      : SmartFlowColors.textPrimary,
                                                ),
                                                maxLines: 1,
                                                overflow: TextOverflow.ellipsis,
                                              ),
                                            ),
                                            Text(
                                              timeStr,
                                              style: const TextStyle(
                                                fontSize: 11.5,
                                                color: SmartFlowColors.textMuted,
                                              ),
                                            ),
                                          ],
                                        ),
                                        const SizedBox(height: 4),
                                        Text(
                                          n.message,
                                          style: const TextStyle(
                                            fontSize: 13,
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
                      },
                    ),
                  ),
              ],
            ),
          );
        },
      ),
    );
  }

  void _openPushDemo() {
    showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      backgroundColor: Colors.transparent,
      builder: (_) => const PushDemoSheet(),
    );
  }

  Future<void> _openNewTramiteSheet() async {
    final result = await showModalBottomSheet<String>(
      context: context,
      isScrollControlled: true,
      backgroundColor: Colors.transparent,
      builder: (_) => const NewTramiteSheet(),
    );
    if (!mounted || result == null) return;

    final String msg;
    final Color bg;
    if (result == 'ONLINE') {
      msg = 'Solicitud enviada a SmartFlow Cloud correctamente.';
      bg = SmartFlowColors.success;
    } else if (result == 'OFFLINE') {
      msg = 'Solicitud guardada localmente en Hive (PENDING SYNC).';
      bg = SmartFlowColors.orangeAccent;
    } else {
      msg = 'Sin conexión: guardado en cola local Hive para sincronizar luego.';
      bg = SmartFlowColors.warning;
    }

    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(msg),
        backgroundColor: bg,
        behavior: SnackBarBehavior.floating,
      ),
    );
  }

  Future<void> _syncNow() async {
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(
        content: Text('Sincronizando cola Hive con SmartFlow Cloud...'),
        duration: Duration(seconds: 2),
        behavior: SnackBarBehavior.floating,
      ),
    );
    final sync = ref.read(syncWorkerProvider);
    await sync.pushPendingTramites();
    await sync.pullTramites();
    final tenantId = ref.read(userProfileProvider)?.tenantId ?? '';
    if (tenantId.isNotEmpty) {
      await sync.fetchAndCachePoliticas(tenantId);
    }
  }

  @override
  Widget build(BuildContext context) {
    final profile = ref.watch(userProfileProvider);
    final isConnected = ref.watch(websocketConnectionStatusProvider);
    final unreadCount = ref.watch(unreadNotificationsCountProvider);
    final syncWorker = ref.read(syncWorkerProvider);

    final greeting = profile?.nombre.isNotEmpty == true
        ? 'Hola, ${profile!.nombre}'
        : 'Mis Trámites';
    final tenantLabel = profile?.tenantNombre.isNotEmpty == true
        ? profile!.tenantNombre
        : 'SmartFlow Cloud';

    return DefaultTabController(
      length: 2,
      child: Scaffold(
        backgroundColor: SmartFlowColors.surface,
        appBar: AppBar(
          titleSpacing: 14,
          toolbarHeight: 68,
          backgroundColor: SmartFlowColors.navy,
          title: const SmartFlowLogo(
            compact: true,
            darkSurface: true,
            showSubtitle: false,
          ),
          actions: [
            IconButton(
              icon: const Icon(Icons.sync_rounded, color: Colors.white),
              tooltip: 'Sincronizar ahora',
              visualDensity: VisualDensity.compact,
              padding: const EdgeInsets.all(6),
              constraints: const BoxConstraints(minWidth: 36, minHeight: 36),
              onPressed: _syncNow,
            ),
            IconButton(
              icon: const Icon(
                Icons.notification_add_outlined,
                color: SmartFlowColors.orangeLight,
              ),
              tooltip: 'Simular Notificación Push',
              visualDensity: VisualDensity.compact,
              padding: const EdgeInsets.all(6),
              constraints: const BoxConstraints(minWidth: 36, minHeight: 36),
              onPressed: _openPushDemo,
            ),
            Badge(
              label: unreadCount > 0 ? Text(unreadCount.toString()) : null,
              isLabelVisible: unreadCount > 0,
              backgroundColor: SmartFlowColors.orangeLight,
              alignment: const Alignment(0.55, -0.55),
              child: IconButton(
                icon: const Icon(Icons.notifications_outlined, color: Colors.white),
                tooltip: isConnected
                    ? 'Notificaciones (Conectado)'
                    : 'Notificaciones (Desconectado)',
                visualDensity: VisualDensity.compact,
                padding: const EdgeInsets.all(6),
                constraints: const BoxConstraints(minWidth: 36, minHeight: 36),
                onPressed: _showNotifications,
              ),
            ),
            Padding(
              padding: const EdgeInsets.only(left: 2, right: 10),
              child: InkWell(
                borderRadius: BorderRadius.circular(999),
                onTap: _showProfile,
                child: CircleAvatar(
                  radius: 15.5,
                  backgroundColor: SmartFlowColors.bluePrimary,
                  child: Text(
                    profile?.initials ?? 'SF',
                    style: const TextStyle(
                      color: Colors.white,
                      fontSize: 12,
                      fontWeight: FontWeight.w800,
                    ),
                  ),
                ),
              ),
            ),
          ],
          bottom: const TabBar(
            indicatorColor: SmartFlowColors.orangeLight,
            indicatorWeight: 3,
            labelColor: Colors.white,
            unselectedLabelColor: Colors.white70,
            tabs: [
              Tab(text: 'En Proceso', icon: Icon(Icons.hourglass_top_rounded, size: 19)),
              Tab(text: 'Historial', icon: Icon(Icons.history_rounded, size: 19)),
            ],
          ),
        ),
        body: Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 760),
            child: ValueListenableBuilder<Box<TramiteModel>>(
              valueListenable: Hive.box<TramiteModel>('tramites_box').listenable(),
              builder: (context, box, _) {
                final todos = box.values.toList().cast<TramiteModel>();
                todos.sort((a, b) {
                  int priority(String status) =>
                      status == 'ERROR' ? 0 : (status == 'PENDING' ? 1 : 2);
                  final cmp = priority(a.syncStatus).compareTo(priority(b.syncStatus));
                  if (cmp != 0) return cmp;
                  return (b.iniciadoEn ?? DateTime.now())
                      .compareTo(a.iniciadoEn ?? DateTime.now());
                });

                bool isFinishedState(TramiteModel t) {
                  final est = t.estado.toUpperCase().trim();
                  return est == 'FINALIZADO' ||
                      est == 'RECHAZADO' ||
                      est == 'COMPLETADO' ||
                      est == 'CANCELADO';
                }

                final totalEnProceso = todos.where((t) => !isFinishedState(t)).length;
                final totalHistorial = todos.where(isFinishedState).length;
                final totalPending = todos
                    .where((t) => t.syncStatus == 'PENDING' || t.syncStatus == 'ERROR')
                    .length;

                final query = _searchQuery.trim().toLowerCase();
                List<TramiteModel> filterList(Iterable<TramiteModel> source) {
                  if (query.isEmpty) return source.toList();
                  return source.where((t) {
                    final policyName =
                        syncWorker.resolvePolicyDisplayName(t.politicaId).toLowerCase();
                    final code = (t.codigoSeguimiento ?? t.offlineId).toLowerCase();
                    return policyName.contains(query) || code.contains(query);
                  }).toList();
                }

                final enProceso = filterList(todos.where((t) => !isFinishedState(t)));
                final historial = filterList(todos.where(isFinishedState));

                return Column(
                  children: [
                    Padding(
                      padding: const EdgeInsets.fromLTRB(16, 14, 16, 6),
                      child: Column(
                        children: [
                          Row(
                            crossAxisAlignment: CrossAxisAlignment.center,
                            children: [
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(
                                      greeting,
                                      style: const TextStyle(
                                        color: SmartFlowColors.navy,
                                        fontSize: 18,
                                        fontWeight: FontWeight.w800,
                                        letterSpacing: -0.3,
                                      ),
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                    ),
                                    const SizedBox(height: 1),
                                    Text(
                                      tenantLabel,
                                      style: const TextStyle(
                                        color: SmartFlowColors.textSecondary,
                                        fontSize: 12.5,
                                        fontWeight: FontWeight.w500,
                                      ),
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                    ),
                                  ],
                                ),
                              ),
                              const SizedBox(width: 10),
                              Container(
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 10,
                                  vertical: 5,
                                ),
                                decoration: BoxDecoration(
                                  color: isConnected
                                      ? SmartFlowColors.successSoft
                                      : SmartFlowColors.dangerSoft,
                                  borderRadius: BorderRadius.circular(999),
                                  border: Border.all(
                                    color: (isConnected
                                            ? SmartFlowColors.success
                                            : SmartFlowColors.danger)
                                        .withValues(alpha: 0.35),
                                  ),
                                ),
                                child: Row(
                                  mainAxisSize: MainAxisSize.min,
                                  children: [
                                    Container(
                                      width: 7.5,
                                      height: 7.5,
                                      decoration: BoxDecoration(
                                        color: isConnected
                                            ? SmartFlowColors.success
                                            : SmartFlowColors.danger,
                                        shape: BoxShape.circle,
                                      ),
                                    ),
                                    const SizedBox(width: 6),
                                    Text(
                                      isConnected ? 'En vivo' : 'Offline',
                                      style: TextStyle(
                                        fontSize: 11.5,
                                        fontWeight: FontWeight.w700,
                                        color: isConnected
                                            ? SmartFlowColors.success
                                            : SmartFlowColors.danger,
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                            ],
                          ),
                          const SizedBox(height: 12),
                          Row(
                            children: [
                              _kpiCard(
                                label: 'En Proceso',
                                value: '$totalEnProceso',
                                color: SmartFlowColors.bluePrimary,
                                icon: Icons.timelapse_rounded,
                              ),
                              const SizedBox(width: 10),
                              _kpiCard(
                                label: 'Finalizados',
                                value: '$totalHistorial',
                                color: SmartFlowColors.success,
                                icon: Icons.verified_rounded,
                              ),
                              const SizedBox(width: 10),
                              _kpiCard(
                                label: 'Pendientes Sync',
                                value: '$totalPending',
                                color: SmartFlowColors.orangeAccent,
                                icon: Icons.cloud_upload_outlined,
                              ),
                            ],
                          ),
                          const SizedBox(height: 12),
                          Row(
                            children: [
                              Expanded(
                                child: TextField(
                                  controller: _searchController,
                                  onChanged: (v) => setState(() => _searchQuery = v),
                                  decoration: InputDecoration(
                                    hintText: 'Buscar trámite o #código...',
                                    prefixIcon: const Icon(Icons.search_rounded, size: 20),
                                    fillColor: Colors.white,
                                    contentPadding: const EdgeInsets.symmetric(
                                      horizontal: 14,
                                      vertical: 12,
                                    ),
                                    suffixIcon: _searchQuery.isNotEmpty
                                        ? IconButton(
                                            icon: const Icon(Icons.close_rounded, size: 18),
                                            onPressed: () {
                                              _searchController.clear();
                                              setState(() => _searchQuery = '');
                                            },
                                          )
                                        : null,
                                  ),
                                ),
                              ),
                              const SizedBox(width: 10),
                              ElevatedButton.icon(
                                style: ElevatedButton.styleFrom(
                                  backgroundColor: SmartFlowColors.blueDark,
                                  foregroundColor: Colors.white,
                                  padding: const EdgeInsets.symmetric(
                                    horizontal: 14,
                                    vertical: 14,
                                  ),
                                ),
                                onPressed: _openNewTramiteSheet,
                                icon: const Icon(Icons.add_rounded, size: 20),
                                label: const Text('Nuevo'),
                              ),
                            ],
                          ),
                        ],
                      ),
                    ),
                    Expanded(
                      child: TabBarView(
                        children: [
                          _buildList(
                            enProceso,
                            syncWorker,
                            'No tienes trámites en proceso.',
                          ),
                          _buildList(
                            historial,
                            syncWorker,
                            'No tienes trámites en el historial.',
                          ),
                        ],
                      ),
                    ),
                  ],
                );
              },
            ),
          ),
        ),
        floatingActionButton: FloatingActionButton.extended(
          backgroundColor: SmartFlowColors.orangeAccent,
          foregroundColor: Colors.white,
          elevation: 4,
          icon: const Icon(Icons.auto_awesome_rounded),
          label: const Text(
            'Asistente IA',
            style: TextStyle(fontWeight: FontWeight.w700),
          ),
          onPressed: () async {
            final result = await showModalBottomSheet<bool>(
              context: context,
              isScrollControlled: true,
              backgroundColor: Colors.transparent,
              builder: (_) => const AssistantBottomSheet(),
            );
            if (result == true) {
              await ref.read(syncWorkerProvider).pullTramites();
            }
          },
        ),
      ),
    );
  }

  Widget _kpiCard({
    required String label,
    required String value,
    required Color color,
    required IconData icon,
  }) {
    return Expanded(
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 10),
        decoration: BoxDecoration(
          color: Colors.white,
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: SmartFlowColors.border),
        ),
        child: Row(
          children: [
            Container(
              padding: const EdgeInsets.all(7),
              decoration: BoxDecoration(
                color: color.withValues(alpha: 0.12),
                borderRadius: BorderRadius.circular(10),
              ),
              child: Icon(icon, size: 17, color: color),
            ),
            const SizedBox(width: 8),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text(
                    value,
                    style: TextStyle(
                      fontSize: 17,
                      fontWeight: FontWeight.w800,
                      color: SmartFlowColors.navy,
                    ),
                  ),
                  Text(
                    label,
                    style: const TextStyle(
                      fontSize: 10.5,
                      color: SmartFlowColors.textSecondary,
                      fontWeight: FontWeight.w600,
                    ),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildList(
    List<TramiteModel> tramites,
    SyncWorker syncWorker,
    String emptyMessage,
  ) {
    if (tramites.isEmpty) {
      return Center(
        child: Padding(
          padding: const EdgeInsets.all(28),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Icon(
                Icons.folder_open_rounded,
                size: 62,
                color: SmartFlowColors.textMuted,
              ),
              const SizedBox(height: 12),
              Text(
                emptyMessage,
                style: Theme.of(context).textTheme.titleMedium,
                textAlign: TextAlign.center,
              ),
              const SizedBox(height: 6),
              Text(
                'Usa "Nuevo" (Online/Offline) o el Asistente IA para iniciar una solicitud.',
                style: Theme.of(context).textTheme.bodyMedium,
                textAlign: TextAlign.center,
              ),
            ],
          ),
        ),
      );
    }

    return RefreshIndicator(
      onRefresh: _syncNow,
      color: SmartFlowColors.bluePrimary,
      child: ListView.separated(
        padding: const EdgeInsets.fromLTRB(16, 10, 16, 92),
        physics: const AlwaysScrollableScrollPhysics(parent: BouncingScrollPhysics()),
        itemCount: tramites.length,
        separatorBuilder: (_, __) => const SizedBox(height: 12),
        itemBuilder: (context, index) {
          final tramite = tramites[index];
          final isErrorSync = tramite.syncStatus == 'ERROR';
          final isPending = tramite.syncStatus != 'SYNCED';
          final accent = StatusBadge.accentColorFor(
            tramite.estado,
            syncStatus: tramite.syncStatus,
          );
          final title = syncWorker.resolvePolicyDisplayName(tramite.politicaId);
          final code = tramite.codigoSeguimiento?.isNotEmpty == true
              ? tramite.codigoSeguimiento!
              : tramite.offlineId;
          final apiTramiteId = (tramite.id != null && tramite.id!.isNotEmpty)
              ? tramite.id!
              : tramite.offlineId;
          final fecha = tramite.iniciadoEn != null
              ? '${tramite.iniciadoEn!.day.toString().padLeft(2, '0')}/${tramite.iniciadoEn!.month.toString().padLeft(2, '0')}/${tramite.iniciadoEn!.year}'
              : '';

          return Card(
            child: InkWell(
              borderRadius: BorderRadius.circular(16),
              onTap: () {
                Navigator.push(
                  context,
                  MaterialPageRoute(
                    builder: (_) => TramiteTrackingScreen(tramite: tramite),
                  ),
                );
              },
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Container(
                          width: 5,
                          height: 48,
                          decoration: BoxDecoration(
                            color: accent,
                            borderRadius: BorderRadius.circular(4),
                          ),
                        ),
                        const SizedBox(width: 12),
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                title,
                                style: const TextStyle(
                                  fontWeight: FontWeight.w700,
                                  fontSize: 15.5,
                                  color: SmartFlowColors.navy,
                                ),
                                maxLines: 2,
                                overflow: TextOverflow.ellipsis,
                              ),
                              const SizedBox(height: 4),
                              Text(
                                fecha.isNotEmpty ? '#$code · $fecha' : '#$code',
                                style: const TextStyle(
                                  fontSize: 12.5,
                                  color: SmartFlowColors.textSecondary,
                                  fontWeight: FontWeight.w500,
                                ),
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                              ),
                            ],
                          ),
                        ),
                        const Icon(
                          Icons.chevron_right_rounded,
                          color: SmartFlowColors.textMuted,
                        ),
                      ],
                    ),
                    const SizedBox(height: 12),
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        StatusBadge(
                          estado: tramite.estado,
                          syncStatus: tramite.syncStatus,
                        ),
                        if (isErrorSync)
                          Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              TextButton.icon(
                                style: TextButton.styleFrom(
                                  foregroundColor: SmartFlowColors.bluePrimary,
                                  backgroundColor: SmartFlowColors.blueSoft,
                                  padding: const EdgeInsets.symmetric(
                                    horizontal: 10,
                                    vertical: 6,
                                  ),
                                  minimumSize: Size.zero,
                                  tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                                ),
                                onPressed: () => syncWorker.retryFailedTramite(tramite),
                                icon: const Icon(Icons.refresh_rounded, size: 15),
                                label: const Text(
                                  'Reintentar',
                                  style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
                                ),
                              ),
                              const SizedBox(width: 6),
                              TextButton.icon(
                                style: TextButton.styleFrom(
                                  foregroundColor: SmartFlowColors.danger,
                                  backgroundColor: SmartFlowColors.dangerSoft,
                                  padding: const EdgeInsets.symmetric(
                                    horizontal: 10,
                                    vertical: 6,
                                  ),
                                  minimumSize: Size.zero,
                                  tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                                ),
                                onPressed: () => syncWorker.discardFailedTramite(tramite),
                                icon: const Icon(Icons.delete_outline_rounded, size: 15),
                                label: const Text(
                                  'Descartar',
                                  style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
                                ),
                              ),
                            ],
                          )
                        else if (!isPending)
                          TextButton.icon(
                            style: TextButton.styleFrom(
                              foregroundColor: SmartFlowColors.bluePrimary,
                              backgroundColor: SmartFlowColors.blueSoft,
                              padding: const EdgeInsets.symmetric(
                                horizontal: 12,
                                vertical: 6,
                              ),
                              minimumSize: Size.zero,
                              tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                            ),
                            onPressed: () {
                              Navigator.push(
                                context,
                                MaterialPageRoute(
                                  builder: (_) => PrerequisitosScreen(
                                    tramiteId: apiTramiteId,
                                    tramiteCodigo: code,
                                  ),
                                ),
                              );
                            },
                            icon: const Icon(Icons.folder_open_rounded, size: 16),
                            label: const Text(
                              'Documentos',
                              style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700),
                            ),
                          ),
                      ],
                    ),
                  ],
                ),
              ),
            ),
          );
        },
      ),
    );
  }
}
