import { modal, runtime, text, currencies, date, companyPath, request, showNotice, showSessionError, input, actionButton, bindForm, errorBox } from './core.js';

export function dialogForm(title, content, submitLabel, save, danger = false) {
    modal.innerHTML = `<div class="row between"><h2 id="modal-title">${text(title)}</h2>${actionButton('Закрыть', 'close-modal')}</div>
        <form class="form-grid">${content}${errorBox}
        <div class="wide"><button class="btn ${danger ? 'danger' : 'primary'}" type="submit">${text(submitLabel)}</button></div></form>`;
    bindForm(modal.querySelector('form'), async data => {
        await save(data);
        if (modal.open) modal.close();
    });
    for (const field of modal.querySelectorAll('input[inputmode=decimal]')) {
        field.addEventListener('input', () => {
            if (!field.value.includes('.')) return;
            const caret = field.selectionStart;
            field.value = field.value.replaceAll('.', ',');
            field.setSelectionRange(caret, caret);
        });
    }
    const vehicle = modal.querySelector('[name=vehicle]');
    vehicle?.addEventListener('input', () => {
        const caret = vehicle.selectionStart;
        vehicle.value = vehicle.value.toUpperCase();
        vehicle.setSelectionRange(caret, caret);
    });
    modal.showModal();
}

export function confirmation(title, description, label, save) {
    dialogForm(title, `<p class="wide">${text(description)}</p>`, label, save, true);
}

export function amountFields(label, name, value, currency = 'KZT', vatIncluded = false) {
    return input(label, name, String(value ?? 0).replace('.', ','), 'inputmode="decimal" required maxlength="16" pattern="[0-9]{1,13}([,.][0-9]{1,2})?"')
        + `<label>Валюта<select name="currency">${Object.entries(currencies).map(([code, title]) => `<option value="${code}" ${code === currency ? 'selected' : ''}>${title}</option>`).join('')}</select></label>`
        + `<label>НДС<select name="vatIncluded"><option value="false">Без НДС</option><option value="true" ${vatIncluded ? 'selected' : ''}>С НДС</option></select></label>`;
}

export function payloadForAmount(data, name) {
    const payload = Object.fromEntries(data);
    if (name in payload) {
        payload[name] = payload[name].replace(',', '.');
        payload.vatIncluded = payload.vatIncluded === 'true';
    }
    return payload;
}

export { isoDate } from './dateValidation.js';

export function dateInput(label, name, value, required = true) {
    return input(label, name, value ? date(value) : '', `placeholder="ДД.ММ.ГГГГ" ${required ? 'required' : ''} maxlength="10" pattern="[0-9]{2}\\.[0-9]{2}\\.[0-9]{4}"`);
}

export async function loadForm(kind, render) {
    const version = runtime.navigation;
    try {
        const entries = await request(`${companyPath()}/directory?kind=${kind}`);
        if (version === runtime.navigation && !modal.open) render(entries);
    } catch (error) {
        if (error.status === 403 && version === runtime.navigation && !modal.open) render([]);
        else if (!showSessionError(error)) showNotice(error.message);
    }
}

export function directoryField(label, name, value, id, entries) {
    const current = entries.find(entry => entry.id === id);
    return input(label, name, current ? directoryLabel(current) : value, 'required maxlength="180" list="directory-options"')
        + `<datalist id="directory-options">${entries.map(entry => `<option value="${text(directoryLabel(entry))}"></option>`).join('')}</datalist>`;
}

export const directoryLabel = entry => `${entry.legalName} · ${entry.taxId}`;

export function linkCounterparty(payload, name, entries) {
    const entry = entries.find(item => directoryLabel(item) === payload[name]);
    if (entry) {
        payload[name] = entry.legalName;
        payload[`${name}Id`] = entry.id;
        if (name === 'carrier' && !payload.carrierPhone) payload.carrierPhone = entry.phone;
    }
}
