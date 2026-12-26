/// Configuración de entorno para la app móvil BPM.
///
/// Activa producción en compilación con `--dart-define=USE_PROD=true`
/// junto con `--dart-define=BPM_API_URL=...`, `BPM_WS_URL=...` y `BPM_AI_URL=...`.
class AppConfig {
  AppConfig._();

  /// ═══ ACTIVAR PRODUCCIÓN EN COMPILACIÓN (--dart-define=USE_PROD=true) ═══
  static const bool useProd =
      bool.fromEnvironment('USE_PROD', defaultValue: false);

  // ── URLs de Producción (inyectadas en build mediante --dart-define) ──
  static const String _prodApiUrl = String.fromEnvironment(
    'BPM_API_URL',
    defaultValue: 'https://bpm-backend-core-qhorwtvtra-uc.a.run.app/api',
  );
  static const String _prodWsUrl = String.fromEnvironment(
    'BPM_WS_URL',
    defaultValue: 'wss://bpm-backend-core-qhorwtvtra-uc.a.run.app/ws-bpm',
  );

  // ── URLs de Desarrollo Local (externalizadas mediante --dart-define=DEV_HOST=...) ──
  static const String _devHost = String.fromEnvironment(
    'DEV_HOST',
    defaultValue: '192.168.100.31',
  );
  static const String _customApiBaseUrl = String.fromEnvironment(
    'API_BASE_URL',
    defaultValue: '',
  );
  static const String _devApiUrlWeb = 'http://localhost:8080/api';
  static const String _devApiUrlMobile = 'http://$_devHost:8080/api';
  static const String _devWsUrlWeb = 'ws://localhost:8080/ws-bpm';
  static const String _devWsUrlMobile = 'ws://$_devHost:8080/ws-bpm';

  /// URL base de la API REST según el entorno y la plataforma.
  static String get apiUrl {
    if (_customApiBaseUrl.isNotEmpty) return _customApiBaseUrl;
    if (useProd) return _prodApiUrl;
    // En desarrollo, diferencia entre web y mobile
    return const bool.fromEnvironment('dart.library.html', defaultValue: false)
        ? _devApiUrlWeb
        : _devApiUrlMobile;
  }

  /// URL del WebSocket STOMP según el entorno y la plataforma.
  static String get wsUrl {
    if (useProd) return _prodWsUrl;
    return const bool.fromEnvironment('dart.library.html', defaultValue: false)
        ? _devWsUrlWeb
        : _devWsUrlMobile;
  }

  static const String _customAiUrl = String.fromEnvironment(
    'BPM_AI_URL',
    defaultValue: '',
  );

  /// URL del Gateway de IA autenticado en Spring Boot (`/api/ai-proxy`) o override `BPM_AI_URL`.
  static String get aiServiceUrl {
    if (_customAiUrl.isNotEmpty) return _customAiUrl;
    return '$apiUrl/ai-proxy';
  }
}
