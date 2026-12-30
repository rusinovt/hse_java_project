import { app, statuses, text, tag, formatNumber, money, date, transportType, labelOrder, companyPath, request, downloadFile, showNotice, showSessionError, input, actionButton } from './core.js';
import { renderShell, heading, page } from './navigation.js';
import { numberCard } from './orders.js';
import { ratesTable, rateForm } from './rates.js';
import { delegationsForm } from './delegations.js';
import { settlementPage } from './settlements.js';
import { openDocumentForm } from './documents.js';
import { trackingTable, paymentPlanForm, trackingForm } from './tracking.js';
import { dialogForm, confirmation, loadForm } from './forms.js';
import { orderForm } from './orderForm.js';
import { tripForm } from './tripForm.js';
import { statusForm } from './status.js';

export function renderDetail(company, detail) {
    const {order, trips, nextStatuses, history, tracking, tripFinance} = detail;
    const editable = company.permissions.includes('ORDERS_EDIT') && !['CLOSED', 'CANCELLED'].includes(order.status);
    const canManageStatus = company.permissions.includes('ORDERS_EDIT');
    const canApproveCancellation = canManageStatus && (!order.documentsIssued || company.permissions.includes('APPROVE_REPLACEMENT'));
    const canRemoveTrip = editable && !order.documentsIssued && ['NEW', 'CONFIRMED'].includes(order.status);
    const finance = order.finance;
    renderShell(`${heading(company.name, labelOrder(order.id), actionButton('Все заказы', 'orders'))}
        <div class="stack"><section class="panel stack"><div class="row between"><h2>${text(order.client)}</h2>${tag(order.status)}</div>
        ${order.clientTaxId ? `<p class="muted small">ИИН/БИН/ИНН: ${text(order.clientTaxId)}</p>` : ''}
        <div class="detail-grid"><div><p class="small muted">Маршрут</p><p>${text(order.origin)} → ${text(order.destination)}</p></div>
            <div><p class="small muted">Тип перевозки</p><p>${transportType(order.domestic)}</p></div>
            <div><p class="small muted">Погрузка и выгрузка</p><p>${date(order.loadDate)} — ${date(order.deliveryDate)}</p></div>
            <div class="wide"><p class="small muted">Груз</p><p>${text(order.cargo)}</p></div></div>
        ${order.cancellationReason ? `<p class="danger">Причина отмены: ${text(order.cancellationReason)}</p>` : ''}
        ${order.pendingCancellation ? `<p class="danger">Запрошена отмена: ${text(order.pendingCancellation)}</p>` : ''}
        ${order.replacesOrderId ? `<p>Взамен заказа ${actionButton(labelOrder(order.replacesOrderId), 'open-order', `data-id="${order.replacesOrderId}"`)}</p>` : ''}
        <div class="row">${editable ? actionButton('Изменить заказ', 'edit-order') : ''}
        ${finance && canManageStatus && order.status !== 'CANCELLED' && !order.pendingCancellation ? actionButton('Скачать документ Word', 'export-word') : ''}
        ${finance && canManageStatus && order.documentsIssued && order.status !== 'CANCELLED' && !order.pendingCancellation ? actionButton('Создать замену', 'replace-order') : ''}
        ${canManageStatus ? actionButton('Временный доступ', 'delegate-order') : ''}
        ${detail.signedPdf ? actionButton('Скачать подписанный PDF', 'download-signed') : ''}
        ${nextStatuses.length ? actionButton('Изменить статус', 'change-status', '', 'primary') : ''}
        ${canManageStatus && order.pendingCancellation ? (canApproveCancellation ? actionButton('Подтвердить отмену', 'confirm-cancel', '', 'danger') : '') + actionButton('Отозвать запрос', 'undo-cancel') : ''}
        ${canApproveCancellation && order.status === 'CANCELLED' ? actionButton('Восстановить заказ', 'undo-cancel') : ''}</div></section>
        ${finance ? `<section class="numbers" aria-label="Финансы заказа">${numberCard('Ставка клиента без НДС', money(finance.incomeWithoutVat ?? finance.income, finance.currency))}
            ${numberCard('Расходы по рейсам', money(finance.expenses, finance.currency))}${numberCard('Маржа', money(finance.margin, finance.currency), true)}
            ${numberCard('Маржа, %', finance.marginPercent == null ? '—' : formatNumber.format(finance.marginPercent) + '%')}</section>
            ${finance.expenses == null ? '<p class="muted">Чтобы увидеть маржу до налогов, укажите курс для каждого рейса с другой валютой.</p>' : ''}` : ''}
        <section class="panel"><div class="row between"><h2>Рейсы</h2>${editable && !order.documentsIssued ? actionButton('Добавить рейс', 'new-trip', '', 'primary') : ''}</div>
            ${editable && !order.documentsIssued && trips.length ? '<p class="muted small">Если этапы выполняют разные перевозчики, отдельные заказы позволят рассчитать прибыль каждого этапа.</p>' : ''}
            ${trips.length ? `<div class="table-wrap"><table aria-label="Рейсы заказа"><thead><tr><th>Маршрут</th><th>Перевозчик</th><th>Водитель</th><th>ТС</th>
                ${finance ? '<th>Расход</th>' : ''}${editable ? '<th>Действия</th>' : ''}</tr></thead><tbody>
                ${trips.map(trip => `<tr><td>${text(trip.origin)} → ${text(trip.destination)}${trip.routeDetails ? `<br><span class="muted small">${text(trip.routeDetails)}</span>` : ''}</td><td>${text(trip.carrier)}${trip.carrierTaxId ? `<br><span class="muted small">${text(trip.carrierTaxId)}</span>` : ''}<br>${text(trip.carrierPhone)}</td>
                <td>${text(trip.driver)}<br>${text(trip.driverPhone)}</td><td>${text(trip.vehicle)}</td>${finance ? `<td>${money(order.domestic && trip.vatIncluded ? trip.cost / (1 + (order.vatPercent ?? 0) / 100) : trip.cost, trip.currency)}<br><span class="muted small">без НДС</span></td>` : ''}
                ${editable ? `<td><div class="row">${actionButton('Изменить', 'edit-trip', `data-id="${trip.id}"`)}
                    ${canRemoveTrip ? actionButton('Удалить', 'remove-trip', `data-id="${trip.id}"`, 'danger') : ''}</div></td>` : ''}</tr>`).join('')}
                </tbody></table></div>` : '<p class="empty">Рейсы ещё не добавлены.</p>'}</section>
        ${finance ? ratesTable(order, trips, tripFinance, canManageStatus) : ''}
        ${finance ? trackingTable(tracking, order, canManageStatus) : ''}
        <section class="panel stack"><h2>История заказа</h2><ul class="history">${history.map(event => `<li>
            <div>${text(event.detail.replace(/\b(NEW|CONFIRMED|READY|IN_TRANSIT|DELIVERED|CLOSED|CANCELLED)\b/g, match => statuses[match]))}</div>
            <div class="small muted">${text(event.actor)} · ${text(new Date(event.createdAt).toLocaleString('ru-KZ'))}</div></li>`).join('')}</ul></section></div>`);
    app.querySelector('[data-action=edit-order]')?.addEventListener('click', () => loadForm('CLIENT', entries => orderForm(order, entries)));
    const signedPath = `${companyPath()}/orders/${order.id}/signed-pdf`;
    app.querySelector('[data-action=download-signed]')?.addEventListener('click', async () => {
        try { downloadFile(await request(signedPath), `signed-order-${order.id}.pdf`); }
        catch (error) { if (!showSessionError(error)) showNotice(error.message); }
    });
    app.querySelector('[data-action=export-word]')?.addEventListener('click', () => void openDocumentForm(company, detail));
    app.querySelector('[data-action=replace-order]')?.addEventListener('click', () => dialogForm('Создать заказ взамен выпущенного',
        '<p class="wide">В новом заказе можно изменить ставку. По исходному заказу будет запрошено аннулирование.</p>'
        + input('Причина', 'reason', '', 'required maxlength="250"'), 'Создать замену', async data => {
            const result = await request(`${companyPath()}/orders/${order.id}/replacement`, 'POST', Object.fromEntries(data));
            await page('detail', result.order.id);
        }));
    app.querySelector('[data-action=delegate-order]')?.addEventListener('click', () => void delegationsForm(order));
    app.querySelector('[data-action=new-trip]')?.addEventListener('click', () => loadForm('CARRIER', entries => tripForm(order, null, entries)));
    app.querySelectorAll('[data-action=edit-trip]').forEach(button => button.addEventListener('click', () =>
        loadForm('CARRIER', entries => tripForm(order, trips.find(trip => trip.id === Number(button.dataset.id)), entries))));
    app.querySelectorAll('[data-action=trip-tracking]').forEach(button => button.addEventListener('click', () =>
        trackingForm(order, tracking.find(item => item.tripId === Number(button.dataset.id)))));
    app.querySelectorAll('[data-action=trip-payment-plan]').forEach(button => button.addEventListener('click', () => {
        const id = Number(button.dataset.id);
        void paymentPlanForm(order, trips.find(trip => trip.id === id), tracking.find(item => item.tripId === id));
    }));
    app.querySelectorAll('[data-action=trip-settlement]').forEach(button => button.addEventListener('click', () => {
        const trip = trips.find(item => item.id === Number(button.dataset.id));
        void settlementPage(order, trip, canManageStatus && order.status !== 'CANCELLED');
    }));
    app.querySelectorAll('[data-action=trip-rate]').forEach(button => button.addEventListener('click', () => {
        const id = Number(button.dataset.id);
        rateForm(order, trips.find(trip => trip.id === id), tripFinance.find(item => item.tripId === id));
    }));
    app.querySelectorAll('[data-action=remove-trip]').forEach(button => button.addEventListener('click', () => {
        const path = `${companyPath()}/orders/${order.id}/trips/${button.dataset.id}`;
        confirmation('Удалить рейс?', 'Удаление пересчитает расходы по заказу.', 'Удалить рейс', async () => {
            await request(path, 'DELETE');
            await page('detail', order.id);
        });
    }));
    app.querySelector('[data-action=change-status]')?.addEventListener('click', () => statusForm(order, nextStatuses));
    for (const [action, label, method, suffix] of [['confirm-cancel', 'Подтвердить отмену', 'POST', '/confirm'],
        ['undo-cancel', order.pendingCancellation ? 'Отозвать запрос' : 'Восстановить заказ', 'DELETE', '']]) {
        app.querySelector(`[data-action=${action}]`)?.addEventListener('click', () => confirmation(label, labelOrder(order.id), label, async () => {
            await request(`${companyPath()}/orders/${order.id}/cancellation${suffix}`, method);
            await page('detail', order.id);
        }));
    }
}
