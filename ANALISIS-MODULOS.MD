# Análisis de Módulos y Funcionalidades del Sistema (BPM Inteligente)


## 1. Módulo Core de BPM y Flujos de Trabajo (Workflow Engine)
Controla el ciclo de vida de los procesos, las definiciones de rutas y los formularios asociados.
* **Gestión de Trámites (`TramiteController`):** Orquestación, avance de estado, rechazo y seguimiento de trámites en ejecución.
* **Motor de Políticas (`PoliticaController`):** Definición de reglas de negocio, flujos (canvas) y condiciones de transición.
* **Formularios Dinámicos (`FormularioController`):** Estructuración y validación de plantillas dinámicas de captura de datos vinculadas a los trámites.
* **Proyectos (`ProyectoController`):** Agrupación y clasificación de trámites.

## 2. Módulo de Gestión Documental y Colaboración
Administra la creación, almacenamiento y edición en tiempo real de documentos vinculados a los procesos.
* **Edición Colaborativa (`DocumentoColaborativoController`, `ColaboracionController`):** Sockets y CRDTs para edición multiusuario en tiempo real.
* **Repositorio y Archivos (`ArchivoController`, `RepositorioController`):** Subida, almacenamiento y gestión de adjuntos (imágenes, PDFs).
* **Control de Versiones (`DocumentoBorradorController`, `DocumentoController`):** Gestión del ciclo de vida de un documento desde borrador hasta su publicación final.

## 3. Módulo de Inteligencia Artificial (AI & ML)
Integra capacidades analíticas y generativas de IA conectando el Backend con el AI Microservice.
* **Predicción y Analítica (`MlAnalysisController`):** Invocación de modelos ML para predecir cuellos de botella y evaluar tiempos de resolución en trámites.
* **Asistente y NLP (`ChatbotController`, `AiController`):** Chatbot para consulta de procesos, transcripción/generación de voz (STT/TTS) y enrutamiento inteligente basado en lenguaje natural.

## 4. Módulo de Analítica, Monitoreo y Dashboards
Centraliza la visualización de métricas de negocio, seguimiento operativo en tiempo real y resultados de los modelos predictivos.
* **Dashboard Analítico NLP & BI (`NlpAnalyticsDashboardComponent` / `/analytics`):** Panel interactivo con gráficos dinámicos (Apache ECharts) que permite realizar consultas en lenguaje natural (NLP) traducidas automáticamente en pipelines de agregación de MongoDB ejecutadas en tiempo real.
* **Monitor de Procesos en Tiempo Real (`MonitorComponent`):** Pantalla de supervisión en vivo para seguir el progreso, las transiciones y el estado operativo de los trámites activos.
* **Dashboard de Machine Learning (`MlAnalyticsComponent` / `MlAnalysisController`):** Visualización de cuellos de botella proyectados por modelos predictivos, estimación de tiempos de resolución y simulación de instancias de procesos (`/api/ml/simulate`).
* **Dashboard de Deep Learning y Anomalías (`TensorflowDashboardComponent`):** Monitoreo visual de modelos neuronales (TensorFlow / Autoencoders) para la detección de comportamientos atípicos y auditoría de anomalías en los flujos.
* **Exportación y Reportes de Gestión (`AuditController` / WeasyPrint):** Generación y descarga de informes analíticos y registros de auditoría en formatos Excel (Apache POI) y PDF (OpenPDF / WeasyPrint) con filtrado multicriterio.

## 5. Módulo de Movilidad y Trabajo Offline (App Móvil)
Extiende las capacidades del sistema a dispositivos móviles garantizando continuidad operativa sin conectividad constante.
* **Portal Móvil de Trámites (`bpm_mobile_client`):** Aplicación multiplataforma (Flutter) para que clientes y funcionarios consulten prerrequisitos, creen trámites e inicien seguimiento desde dispositivos Android e iOS.
* **Sincronización sin Conexión (Offline-First):** Cola local de operaciones y consumidor reactivo (`SyncQueueConsumer` / Redis BLPOP) que permite operar sin internet y sincronizar automáticamente los cambios al recuperar la red.
* **Notificaciones Push y Alertas:** Notificaciones en tiempo real vía Firebase Cloud Messaging (FCM) y WebSockets para cambios de estado y asignación de tareas.

## 6. Módulo de Administración Base y Seguridad
Protege los recursos del sistema, gestiona la arquitectura multi-empresa y mantiene la trazabilidad.
* **Gestión Multi-Inquilino (`TenantController`):** Aislamiento seguro de datos, usuarios y configuraciones para operar múltiples organizaciones (ej. CRE, Sinergia) en una única instancia de base de datos.
* **Estructura Organizacional (`DepartamentoController`, `CargoController`, `ClienteController`):** Modelado integral del organigrama institucional, clientes, roles y dependencias.
* **Control de Identidad y Accesos (`AuthController`, `UsuarioController`):** Autenticación robusta con Spring Security y tokens JWT (JJWT), gestión de credenciales y autorización basada en roles (Administrador, Diseñador, Funcionario, Cliente).
* **Trazabilidad y Auditoría (`AuditController`, `RegistroController`):** Registro inmutable de eventos de auditoría (logs) para cumplimiento normativo, control interno y seguridad.

---

## 🛠️ Tecnologías y Stack del Ecosistema

### 🟢 Backend Core (Java / Spring Boot)
* **Framework:** Spring Boot 3.4.4 (Java 17/21).
* **Base de Datos:** Spring Data MongoDB (Transaccional, ReplicaSet).
* **Caché & WebSockets:** Redis (Pub/Sub) y Spring WebSockets (STOMP) para notificaciones y colaboración.
* **Seguridad:** Spring Security con JSON Web Tokens (JJWT 0.12.5).
* **Almacenamiento/Multimedia:** Cloudinary y AWS S3 SDK v2 para gestión de archivos en la nube.
* **Documentos:** LibrePDF (OpenPDF) y Apache POI para reportes y exportación.
* **Notificaciones:** Firebase Admin SDK (FCM) para notificaciones Push.

### 🧠 Microservicio IA (Python / FastAPI)
* **Framework:** FastAPI y Uvicorn.
* **IA Generativa y NLP:** LangChain, Groq API (LLMs rápidos).
* **Machine Learning:** Scikit-learn, TensorFlow y ONNX Runtime.
* **Voz:** ElevenLabs (TTS) y Edge-TTS.
* **Base de Datos:** PyMongo (Conexión directa a MongoDB para análisis sin cargar el Backend Java).

### 🖥️ Frontend Web (Angular)
* **Framework:** Angular 21 (Vite, esbuild).
* **Estilos:** TailwindCSS 4.
* **Colaboración en Tiempo Real:** TipTap (Editor Rich Text) y Yjs (algoritmo CRDT de sincronización).
* **Gráficos:** Apache ECharts (ngx-echarts).
* **Soporte Offline:** Dexie.js (Wrapper de IndexedDB) y Service Workers.

### 📱 Cliente Móvil (Flutter)
* **Framework:** Flutter / Dart (`bpm_mobile_client`).
* **Plataformas:** Android e iOS.
* **Sincronización:** Sync Worker offline-first conectado a cola reactiva.
* **Notificaciones Push:** Firebase Cloud Messaging (FCM).
