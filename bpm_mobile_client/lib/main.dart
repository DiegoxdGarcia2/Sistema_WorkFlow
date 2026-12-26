import 'package:flutter/material.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:hive_flutter/hive_flutter.dart';
import 'package:firebase_core/firebase_core.dart';
import 'core/models/tramite_model.dart';
import 'core/theme/smartflow_theme.dart';
import 'features/notifications/websocket_notification_service.dart';
import 'features/notifications/fcm_service.dart';
import 'core/network/network_provider.dart';
import 'core/navigation/navigation_service.dart';
import 'features/auth/login_screen.dart';
import 'features/sync/sync_worker.dart';

void main() async {
  WidgetsFlutterBinding.ensureInitialized();
  
  // Inicialización de Firebase (con manejo de excepciones seguro)
  try {
    await Firebase.initializeApp();
    debugPrint('[Startup] Firebase inicializado con éxito.');
  } catch (e) {
    debugPrint('[Startup] Error inicializando Firebase. Las notificaciones push no funcionarán: $e');
  }
  
  // Inicialización de Hive Offline-First
  await Hive.initFlutter();
  Hive.registerAdapter(TramiteModelAdapter());
  
  // Abrimos la caja (box) de Hive donde se almacenan los trámites localmente
  await Hive.openBox<TramiteModel>('tramites_box');
  final authBox = await Hive.openBox('auth_box');
  await hydrateSecureToken();

  if (kDebugMode) {
    debugPrint('[Startup] Hive auth_box clienteId: ${authBox.get('clienteId')}');
  }

  runApp(const ProviderScope(child: BpmMobileApp()));
}

class BpmMobileApp extends ConsumerStatefulWidget {
  const BpmMobileApp({super.key});

  @override
  ConsumerState<BpmMobileApp> createState() => _BpmMobileAppState();
}

class _BpmMobileAppState extends ConsumerState<BpmMobileApp> {
  @override
  void initState() {
    super.initState();
    // Iniciar el worker de sincronización y el servicio FCM en background de manera silenciosa
    WidgetsBinding.instance.addPostFrameCallback((_) {
      ref.read(syncWorkerProvider).startListening();
      ref.read(fcmServiceProvider).init();
    });
  }

  @override
  Widget build(BuildContext context) {
    ref.listen<bool>(sessionExpiredProvider, (previous, expired) {
      if (expired) {
        ref.read(sessionExpiredProvider.notifier).reset();
        scaffoldMessengerKey.currentState?.showSnackBar(
          const SnackBar(
            content: Text('Tu sesión expiró. Inicia sesión nuevamente.'),
            behavior: SnackBarBehavior.floating,
          ),
        );
        navigatorKey.currentState?.pushAndRemoveUntil(
          MaterialPageRoute(builder: (_) => const LoginScreen()),
          (route) => false,
        );
      }
    });

    // Escuchar cambios en la autenticación para conectar/desconectar las notificaciones en tiempo real
    ref.listen<String?>(clientIdProvider, (previous, next) {
      if (next != null && next.isNotEmpty) {
        ref.read(websocketNotificationServiceProvider).connect();
        ref.read(fcmServiceProvider).registerTokenOnBackend();
      } else {
        ref.read(websocketNotificationServiceProvider).disconnect();
      }
    });

    return MaterialApp(
      navigatorKey: navigatorKey,
      scaffoldMessengerKey: scaffoldMessengerKey,
      title: 'SmartFlow BPM',
      debugShowCheckedModeBanner: false,
      theme: SmartFlowTheme.light(),
      home: const LoginScreen(),
    );
  }
}
