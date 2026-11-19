package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.*;
import com.bpm.inteligente.domain.enums.AccionDocumento;
import com.bpm.inteligente.domain.enums.EstadoRegistro;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.repository.AuditLogRepository;
import com.bpm.inteligente.repository.DocumentoBorradorRepository;
import com.bpm.inteligente.repository.DocumentoVersionadoRepository;
import com.bpm.inteligente.repository.RegistroActividadRepository;
import com.bpm.inteligente.repository.TramiteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DocumentoServiceTest {

    @Mock
    private DocumentoVersionadoRepository documentoRepo;

    @Mock
    private TramiteRepository tramiteRepo;

    @Mock
    private RegistroActividadRepository registroRepo;

    @Mock
    private PoliticaNegocioService politicaService;

    @Mock
    private S3StorageService s3StorageService;

    @Mock
    private S3KeyBuilderService s3KeyBuilder;

    @Mock
    private DocumentoBorradorRepository borradorRepo;

    @Mock
    private ColaboracionService colaboracionService;

    @Mock
    private DocumentoPermissionService permissionService;

    @Mock
    private AuditService auditService;

    @Mock
    private AuditLogRepository auditLogRepo;

    @InjectMocks
    private DocumentoService documentoService;

    private Usuario usuarioFuncionario;
    private Usuario usuarioAdmin;
    private Tramite tramite;
    private PoliticaNegocio politica;
    private RegistroActividad registroActividad;

    @BeforeEach
    void setUp() {
        usuarioFuncionario = Usuario.builder()
                .id("user-1")
                .tenantId("tenant-1")
                .nombre("Juan")
                .apellido("Perez")
                .email("juan@mail.com")
                .rol(RolUsuario.FUNCIONARIO)
                .departamentoId("dept-ventas")
                .build();

        usuarioAdmin = Usuario.builder()
                .id("admin-1")
                .tenantId("tenant-1")
                .nombre("Admin")
                .apellido("BPM")
                .email("admin@mail.com")
                .rol(RolUsuario.ADMINISTRADOR)
                .build();

        tramite = Tramite.builder()
                .id("tramite-1")
                .tenantId("tenant-1")
                .clienteId("client-123")
                .politicaId("politica-1")
                .build();

        // Estructura de la politica con calles y actividades
        Actividad actividadVentas = Actividad.builder()
                .id("act-1")
                .nombre("Registrar Venta")
                .build();

        Calle calleVentas = Calle.builder()
                .id("calle-1")
                .nombre("Calle Ventas")
                .departamentoId("dept-ventas")
                .actividades(List.of(actividadVentas))
                .build();

        politica = PoliticaNegocio.builder()
                .id("politica-1")
                .nombre("Politica de Ventas")
                .calles(List.of(calleVentas))
                .build();

        registroActividad = RegistroActividad.builder()
                .id("reg-1")
                .tramiteId("tramite-1")
                .actividadId("act-1")
                .estado(EstadoRegistro.EN_PROGRESO)
                .build();
    }

    @Test
    void subirDocumento_Exitoso() {
        // Arrange
        String nombreArchivo = "factura.pdf";
        byte[] contenido = "factura content".getBytes();
        String contentType = "application/pdf";
        String expectedS3Key = "tenants/tenant-1/clientes/client-123/politicas/politica-1/tramites/tramite-1/v1_factura.pdf";
        String presignedUrl = "https://mock-s3/factura.pdf";

        when(tramiteRepo.findById("tramite-1")).thenReturn(Optional.of(tramite));
        when(registroRepo.findByTramiteId("tramite-1")).thenReturn(List.of(registroActividad));
        when(politicaService.buscarPorId("politica-1")).thenReturn(politica);
        when(s3KeyBuilder.buildKey(tramite, "v1_" + nombreArchivo)).thenReturn(expectedS3Key);
        when(s3StorageService.generatePresignedUrl(expectedS3Key)).thenReturn(presignedUrl);
        when(documentoRepo.save(any(DocumentoVersionado.class))).thenAnswer(invocation -> invocation.getArgument(0));

        // Act
        DocumentoVersionado result = documentoService.subirDocumento(
                "tramite-1", nombreArchivo, contenido, contentType, usuarioFuncionario
        );

        // Assert
        assertNotNull(result);
        assertEquals("tramite-1", result.getTramiteId());
        assertEquals("tenant-1", result.getTenantId());
        assertEquals(nombreArchivo, result.getNombreOriginal());
        assertEquals(1, result.getVersionActual());
        assertEquals("ACTIVO", result.getEstado());
        assertEquals(1, result.getHistorial().size());

        DocumentoVersionado.Revision rev = result.getHistorial().get(0);
        assertEquals(1, rev.getVersion());
        assertEquals(expectedS3Key, rev.getS3Key());
        assertEquals(presignedUrl, rev.getS3Url());
        assertEquals(AccionDocumento.CREACION, rev.getAccion());
        assertEquals(usuarioFuncionario.getId(), rev.getUsuarioId());

        verify(s3StorageService, times(1)).uploadFile(eq(expectedS3Key), eq(contenido), eq(contentType));
        verify(documentoRepo, times(1)).save(any(DocumentoVersionado.class));
    }

    @Test
    void subirDocumento_AdminBypassesCalleCheck() {
        // Arrange
        String nombreArchivo = "factura.pdf";
        byte[] contenido = "factura content".getBytes();
        String contentType = "application/pdf";
        String expectedS3Key = "tenants/tenant-1/clientes/client-123/politicas/politica-1/tramites/tramite-1/v1_factura.pdf";
        String presignedUrl = "https://mock-s3/factura.pdf";

        when(tramiteRepo.findById("tramite-1")).thenReturn(Optional.of(tramite));
        when(s3KeyBuilder.buildKey(tramite, "v1_" + nombreArchivo)).thenReturn(expectedS3Key);
        when(s3StorageService.generatePresignedUrl(expectedS3Key)).thenReturn(presignedUrl);
        when(documentoRepo.save(any(DocumentoVersionado.class))).thenAnswer(invocation -> invocation.getArgument(0));

        // Act
        DocumentoVersionado result = documentoService.subirDocumento(
                "tramite-1", nombreArchivo, contenido, contentType, usuarioAdmin
        );

        // Assert
        assertNotNull(result);
        assertEquals(usuarioAdmin.getId(), result.getHistorial().get(0).getUsuarioId());
        verify(registroRepo, never()).findByTramiteId(anyString());
        verify(politicaService, never()).buscarPorId(anyString());
    }

    @Test
    void subirDocumento_Error_TenantDiferente() {
        // Arrange
        usuarioFuncionario.setTenantId("otro-tenant");
        when(tramiteRepo.findById("tramite-1")).thenReturn(Optional.of(tramite));

        // Act & Assert
        BusinessRuleException exception = assertThrows(BusinessRuleException.class, () -> {
            documentoService.subirDocumento("tramite-1", "doc.pdf", new byte[0], "application/pdf", usuarioFuncionario);
        });

        assertTrue(exception.getMessage().contains("El trámite no pertenece al tenant del usuario"));
        verify(s3StorageService, never()).uploadFile(anyString(), any(), anyString());
    }

    @Test
    void subirDocumento_Error_CalleNoAutorizada() {
        // Arrange
        usuarioFuncionario.setDepartamentoId("dept-contabilidad"); // No coincide con "dept-ventas"
        when(tramiteRepo.findById("tramite-1")).thenReturn(Optional.of(tramite));
        when(registroRepo.findByTramiteId("tramite-1")).thenReturn(List.of(registroActividad));
        when(politicaService.buscarPorId("politica-1")).thenReturn(politica);

        // Act & Assert
        BusinessRuleException exception = assertThrows(BusinessRuleException.class, () -> {
            documentoService.subirDocumento("tramite-1", "doc.pdf", new byte[0], "application/pdf", usuarioFuncionario);
        });

        assertTrue(exception.getMessage().contains("Tu departamento no pertenece a la calle activa"));
        verify(s3StorageService, never()).uploadFile(anyString(), any(), anyString());
    }

    @Test
    void subirDocumento_Error_SinActividadesActivas() {
        // Arrange
        when(tramiteRepo.findById("tramite-1")).thenReturn(Optional.of(tramite));
        when(registroRepo.findByTramiteId("tramite-1")).thenReturn(List.of()); // Lista vacía, no hay activas

        // Act & Assert
        BusinessRuleException exception = assertThrows(BusinessRuleException.class, () -> {
            documentoService.subirDocumento("tramite-1", "doc.pdf", new byte[0], "application/pdf", usuarioFuncionario);
        });

        assertTrue(exception.getMessage().contains("No hay actividades activas actualmente"));
    }

    @Test
    void registrarDocumentoPreexistente_NoDuplicaSiYaExistePorId() {
        DocumentoVersionado existente = DocumentoVersionado.builder()
                .id("doc-uuid-1")
                .tramiteId("tramite-1")
                .tenantId("tenant-1")
                .nombreOriginal("requisito.pdf")
                .build();

        when(tramiteRepo.findById("tramite-1")).thenReturn(Optional.of(tramite));
        when(documentoRepo.findById("doc-uuid-1")).thenReturn(Optional.of(existente));

        DocumentoVersionado result = documentoService.registrarDocumentoPreexistente(
                "tramite-1", "requisito.pdf", "doc-uuid-1", "application/pdf", usuarioFuncionario);

        assertSame(existente, result);
        verify(documentoRepo, never()).save(any());
        verify(s3StorageService, never()).uploadFile(anyString(), any(), anyString());
    }

    @Test
    void registrarDocumentoPreexistente_MueveArchivoRaizARutaOrganizadaS3() {
        byte[] content = "%PDF-1.4 sample".getBytes();
        String rootKey = "temp-root-123.pdf";
        String organizedKey = "tenants/CRE/clientes/Juan/politicas/Medidor/tramites/T-1/v1_cedula.pdf";

        when(tramiteRepo.findById("tramite-1")).thenReturn(Optional.of(tramite));
        when(documentoRepo.findById(rootKey)).thenReturn(Optional.empty());
        when(documentoRepo.findByTramiteIdAndEstado("tramite-1", "ACTIVO")).thenReturn(List.of());
        when(s3StorageService.objectExists(rootKey)).thenReturn(true);
        when(s3StorageService.downloadFile(rootKey)).thenReturn(content);
        when(s3KeyBuilder.isCanonicalHumanKey(rootKey)).thenReturn(false);
        when(s3KeyBuilder.buildKey(tramite, "v1_cedula.pdf")).thenReturn(organizedKey);
        when(s3StorageService.generatePresignedUrl(organizedKey)).thenReturn("https://s3.test/" + organizedKey);
        when(permissionService.buildDefaultPermissions(usuarioFuncionario, "GENERAL")).thenReturn(new ArrayList<>());
        when(documentoRepo.save(any(DocumentoVersionado.class))).thenAnswer(inv -> inv.getArgument(0));

        DocumentoVersionado result = documentoService.registrarDocumentoPreexistente(
                "tramite-1", "cedula.pdf", rootKey, "application/pdf", usuarioFuncionario);

        assertNotNull(result);
        assertEquals(organizedKey, result.getHistorial().get(0).getS3Key());
        assertEquals(content.length, result.getTamanoBytes());
        verify(s3StorageService).uploadFile(eq(organizedKey), eq(content), eq("application/pdf"));
        verify(s3StorageService).deleteFile(rootKey);
    }
}
