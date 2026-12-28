package com.erp_maya.receivable.service;

import com.erp_maya.receivable.repository.ClientAdvanceRepository;
import com.erp_maya.common.TenantContext;
import com.erp_maya.receivable.dto.AgingDtos.Aging;
import com.erp_maya.receivable.dto.AgingDtos.BucketRow;
import com.erp_maya.receivable.dto.AgingDtos.ClientRow;
import com.erp_maya.receivable.dto.AgingDtos.InvoiceRow;
import com.erp_maya.receivable.repository.CreditSaleRepository;
import com.erp_maya.receivable.repository.PaymentRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Antigüedad de saldos (CxC aging): trata cada venta a crédito como un documento por
 * cobrar. El vencimiento es el que quedó fijo en la venta (121); saldo = total −
 * notas de crédito − abonos. Lo que pase de ahí no se pierde: queda como saldo a
 * favor del cliente, y así el neto cuadra con v_client_balance.
 */
@Singleton
public class ReceivableAgingService {

    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final BigDecimal EPS = new BigDecimal("0.005");
    private static final List<String> BUCKETS = List.of("current", "1-30", "31-60", "61-90", "90+");

    private final CreditSaleRepository creditSales;
    private final PaymentRepository payments;
    private final ClientAdvanceRepository advances;
    private final TenantContext tenant;

    public ReceivableAgingService(CreditSaleRepository creditSales, PaymentRepository payments, ClientAdvanceRepository advances, TenantContext tenant) {
        this.advances = advances;
        this.creditSales = creditSales;
        this.payments = payments;
        this.tenant = tenant;
    }

    private static BigDecimal bd(Object v) {
        return v != null ? (BigDecimal) v : BigDecimal.ZERO;
    }

    private static String bucketOf(long daysOverdue) {
        if (daysOverdue <= 0) return "current";
        if (daysOverdue <= 30) return "1-30";
        if (daysOverdue <= 60) return "31-60";
        if (daysOverdue <= 90) return "61-90";
        return "90+";
    }

    @Transactional
    public Aging aging() {
        Long companyId = tenant.getCompanyId();
        LocalDate today = LocalDate.now(ZONE);

        List<Object[]> documentos = creditSales.creditSales(companyId);
        Set<Long> abiertos = documentos.stream().map(r -> (Long) r[0]).collect(Collectors.toSet());

        // Abonos a cuenta: no bajan ningún documento en particular, pero sí el
        // saldo del cliente. Sin ellos esta pantalla contradecía a Clientes.
        Map<Long, BigDecimal> unappliedByClient = new HashMap<>();
        Map<Long, String> unappliedNames = new HashMap<>();
        for (Object[] r : payments.unappliedByClient(companyId)) {
            if (r[0] == null) continue;
            Long cid = ((Number) r[0]).longValue();
            unappliedNames.put(cid, (String) r[1]);
            unappliedByClient.put(cid, bd(r[2]));
        }
        // Un abono a un documento que no es de crédito (o que se anuló) tampoco
        // tiene de qué restarse: es saldo a favor.
        Map<Long, BigDecimal> paidBySale = new HashMap<>();
        for (Object[] r : payments.paidBySale(companyId)) {
            if (abiertos.contains((Long) r[0])) paidBySale.merge((Long) r[0], bd(r[1]), BigDecimal::add);
            else aFavor(unappliedByClient, unappliedNames, (Long) r[2], (String) r[3], bd(r[1]));
        }
        // El anticipo que se usó en una factura ya no está a cuenta: la baja a ella.
        for (Object[] r : advances.appliedBySale(companyId)) {
            if (!abiertos.contains((Long) r[0])) continue;
            paidBySale.merge((Long) r[0], bd(r[2]), BigDecimal::add);
            unappliedByClient.merge((Long) r[1], bd(r[2]).negate(), BigDecimal::add);
        }
        // Una nota baja el documento que modifica. La de una venta de contado
        // que se dejó a la cuenta del cliente es saldo a favor.
        Map<Long, BigDecimal> creditedBySale = new HashMap<>();
        for (Object[] r : creditSales.creditNotes(companyId)) {
            Long related = (Long) r[2];
            if (related != null && abiertos.contains(related)) creditedBySale.merge(related, bd(r[3]), BigDecimal::add);
            else aFavor(unappliedByClient, unappliedNames, (Long) r[0], (String) r[1], bd(r[3]));
        }

        List<InvoiceRow> invoices = new ArrayList<>();
        BigDecimal totalReceivable = BigDecimal.ZERO;
        BigDecimal overdue = BigDecimal.ZERO;
        int criticalCount = 0;

        // Resumen por bucket y por cliente.
        Map<String, int[]> bucketCount = new LinkedHashMap<>();
        Map<String, BigDecimal> bucketTotal = new LinkedHashMap<>();
        BUCKETS.forEach(b -> { bucketCount.put(b, new int[]{0}); bucketTotal.put(b, BigDecimal.ZERO); });
        Map<Long, ClientAcc> byClient = new LinkedHashMap<>();

        for (Object[] r : documentos) {
            Long saleId = (Long) r[0];
            String docNumber = (String) r[1];
            Long clientId = (Long) r[2];
            String clientName = (String) r[3];
            LocalDate saleDate = ((Instant) r[4]).atZone(ZONE).toLocalDate();
            BigDecimal amount = bd(r[5]);

            BigDecimal paid = paidBySale.getOrDefault(saleId, BigDecimal.ZERO);
            BigDecimal credited = creditedBySale.getOrDefault(saleId, BigDecimal.ZERO);
            BigDecimal outstanding = amount.subtract(credited).subtract(paid);
            if (outstanding.compareTo(EPS) <= 0) {
                // Saldado. Si se pagó o se acreditó de más, la diferencia es del cliente.
                if (outstanding.signum() < 0) aFavor(unappliedByClient, unappliedNames, clientId, clientName, outstanding.negate());
                continue;
            }

            LocalDate dueDate = r[6] != null ? (LocalDate) r[6] : saleDate;
            long daysOverdue = ChronoUnit.DAYS.between(dueDate, today);
            String bucket = bucketOf(daysOverdue);

            invoices.add(new InvoiceRow(saleId, docNumber, clientId, clientName, saleDate, dueDate,
                    amount, credited, paid, outstanding, daysOverdue, bucket));

            totalReceivable = totalReceivable.add(outstanding);
            if (daysOverdue > 0) overdue = overdue.add(outstanding);
            if (daysOverdue > 60) criticalCount++;

            bucketCount.get(bucket)[0]++;
            bucketTotal.merge(bucket, outstanding, BigDecimal::add);

            ClientAcc acc = byClient.computeIfAbsent(clientId, k -> new ClientAcc(clientName));
            acc.total = acc.total.add(outstanding);
            acc.buckets.merge(bucket, outstanding, BigDecimal::add);
        }

        // Un cliente puede tener saldo a favor sin ningún documento abierto —el
        // anticipo puro—, así que hay que recorrer los abonos a cuenta aparte y
        // no solo restarlos a quienes ya salieron del bucle de documentos.
        BigDecimal unapplied = BigDecimal.ZERO;
        for (Map.Entry<Long, BigDecimal> e : unappliedByClient.entrySet()) {
            unapplied = unapplied.add(e.getValue());
            // Si no tenía documentos abiertos igual entra: su saldo es a favor y
            // omitirlo haría que esta pantalla no cuadrara con la de Clientes.
            ClientAcc acc = byClient.computeIfAbsent(e.getKey(),
                    k -> new ClientAcc(unappliedNames.get(k)));
            acc.unapplied = e.getValue();
            acc.total = acc.total.subtract(e.getValue());
        }

        List<BucketRow> summary = new ArrayList<>();
        for (String b : BUCKETS) {
            summary.add(new BucketRow(b, bucketCount.get(b)[0], bucketTotal.get(b)));
        }

        List<ClientRow> clientRows = byClient.entrySet().stream()
                .map(e -> new ClientRow(e.getKey(), e.getValue().name, e.getValue().total,
                        e.getValue().unapplied, e.getValue().buckets))
                .sorted((a, b) -> b.total().compareTo(a.total()))
                .toList();

        return new Aging(totalReceivable, unapplied, totalReceivable.subtract(unapplied),
                overdue, invoices.size(), criticalCount, summary, invoices, clientRows);
    }

    private static void aFavor(Map<Long, BigDecimal> porCliente, Map<Long, String> nombres,
                               Long clientId, String nombre, BigDecimal monto) {
        if (clientId == null || monto.signum() == 0) return;
        nombres.putIfAbsent(clientId, nombre);
        porCliente.merge(clientId, monto, BigDecimal::add);
    }

    private static final class ClientAcc {
        final String name;
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal unapplied = BigDecimal.ZERO;
        final Map<String, BigDecimal> buckets = new LinkedHashMap<>();
        ClientAcc(String name) { this.name = name; }
    }
}
