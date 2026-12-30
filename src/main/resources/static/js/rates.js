import { text, formatNumber, transportType, companyPath, request, input, actionButton } from './core.js';
import { page } from './navigation.js';
import { dialogForm } from './forms.js';

export const rateText = value => {
    const raw = String(value ?? '');
    const decimal = /e/i.test(raw) ? Number(raw).toFixed(10) : raw;
    return decimal.replace(/(\.\d*?)0+$/, '$1').replace(/\.$/, '').replace('.', ',');
};

export function ratesTable(order, trips, terms, editable) {
    return `<section class="panel stack"><h2>Курсы и налоги по рейсам</h2><p class="muted small">Маржа в заказе показана до налогов.</p>
        <div class="table-wrap"><table><thead><tr><th>Рейс</th><th>Курс в валюту заказа</th><th>Источник и время</th><th>НДС</th><th>КПН</th>${editable ? '<th>Действия</th>' : ''}</tr></thead>
        <tbody>${terms.map(item => {
            const trip = trips.find(candidate => candidate.id === item.tripId);
            const same = trip.currency === order.finance.currency;
            const current = item.exchangeRate != null && item.exchangeFrom === trip.currency && item.exchangeTo === order.finance.currency;
            return `<tr><td>№ ${item.tripId}</td><td>${same ? 'Одинаковая валюта' : current ? `1 ${item.exchangeFrom} = ${text(rateText(item.exchangeRate))} ${item.exchangeTo}` : 'Укажите курс'}</td>
                <td>${current ? text([item.exchangeSource, item.exchangeRecordedAt?.replace('T', ' ')].filter(Boolean).join(' · ') || '—') : '—'}</td>
                <td>${item.vatPercent == null ? '—' : formatNumber.format(item.vatPercent) + '%'}</td>
                <td>${item.incomeTaxPercent == null ? '—' : formatNumber.format(item.incomeTaxPercent) + '%'}</td>
                ${editable ? `<td>${order.status !== 'CANCELLED' ? actionButton('Настроить', 'trip-rate', `data-id="${item.tripId}"`) : '—'}</td>` : ''}</tr>`;
        }).join('')}</tbody></table></div></section>`;
}

export function rateForm(order, trip, terms) {
    const same = trip.currency === order.finance.currency;
    const current = terms.exchangeFrom === trip.currency && terms.exchangeTo === order.finance.currency;
    const decimal = 'inputmode="decimal" maxlength="8" pattern="[0-9]{1,3}([,.][0-9]{1,4})?"';
    const rateFields = same ? '' : input(`Сколько ${order.finance.currency} за 1 ${trip.currency}`, 'exchangeRate', current ? rateText(terms.exchangeRate) : '',
        `inputmode="decimal" maxlength="21" pattern="[0-9]{1,10}([,.][0-9]{1,10})?" ${terms.exchangeLocked ? 'readonly' : ''}`)
        + input('Источник курса (банк или другое)', 'exchangeSource', current ? terms.exchangeSource : '', `maxlength="150" ${terms.exchangeLocked ? 'readonly' : ''}`)
        + input('Дата и время курса', 'exchangeRecordedAt', current ? terms.exchangeRecordedAt : '', `type="datetime-local" ${terms.exchangeLocked ? 'readonly' : ''}`);
    dialogForm(`Курс и налоги рейса № ${trip.id}`, rateFields
        + (order.domestic == null ? `<label>Тип перевозки<select name="domestic"><option value="">Не указан</option><option value="true" ${terms.domestic === true ? 'selected' : ''}>Внутренняя</option><option value="false" ${terms.domestic === false ? 'selected' : ''}>Международная</option></select></label>`
            + input('НДС, %', 'vatPercent', rateText(terms.vatPercent), decimal) : `<p>Тип перевозки и НДС заданы в заказе: ${transportType(order.domestic)}, ${formatNumber.format(order.vatPercent ?? 0)}%.</p>`)
        + input('КПН, %', 'incomeTaxPercent', rateText(terms.incomeTaxPercent), decimal)
        + input('Примечание к расчёту', 'financeNote', terms.financeNote, 'maxlength="500"')
        + `<p class="wide muted small">${terms.exchangeLocked ? 'Курс зафиксирован.' : 'Указанный курс фиксируется при сохранении.'} Если налог не применяется, укажите 0.</p>`, 'Сохранить', async data => {
            const payload = Object.fromEntries(data);
            for (const key of ['exchangeRate', 'vatPercent', 'incomeTaxPercent']) payload[key] = payload[key]?.replace(',', '.') || null;
            payload.exchangeRecordedAt = payload.exchangeRecordedAt || null;
            if (!payload.exchangeRate && (payload.exchangeRecordedAt || payload.exchangeSource?.trim())) {
                throw new Error('Укажите курс или очистите дату и источник курса');
            }
            payload.domestic = order.domestic ?? (payload.domestic ? payload.domestic === 'true' : null);
            if (order.domestic != null) payload.vatPercent = order.vatPercent;
            payload.fromCurrency = trip.currency;
            payload.toCurrency = order.finance.currency;
            await request(`${companyPath()}/orders/${order.id}/trips/${trip.id}/finance`, 'PUT', payload);
            await page('detail', order.id);
        });
}
