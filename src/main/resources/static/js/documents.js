import { modal, runtime, text, date, labelOrder, companyPath, request, downloadFile, showNotice, showSessionError, input } from './core.js';
import { dialogForm, isoDate, dateInput } from './forms.js';

export async function openDocumentForm(company, detail) {
    const version = runtime.navigation;
    try {
        const entities = await request(`${companyPath()}/legal-entities`);
        if (version === runtime.navigation && !modal.open) documentForm(company, detail, entities);
    } catch (error) { if (!showSessionError(error)) showNotice(error.message); }
}

export function documentForm(company, {order, trips, tracking}, entities) {
    const kinds = {INVOICE: 'Счёт на оплату', REQUEST: 'Договор-заявка на перевозку', RETURN: 'Возврат поставщику'};
    const tripOptions = trips.map(trip => `<option value="${trip.id}">№ ${trip.id} · ${text(trip.carrier)}</option>`).join('');
    const requestFields = {customerContact: ['Телефон заказчика',150], loadAddress: ['Адрес погрузки',300], loadContact: ['Контакт погрузки',150],
        unloadingAddress: ['Адрес доставки',300], unloadContact: ['Контакт выгрузки',150], vehicleType: ['Тип ТС',80], vehicleMake: ['Марка ТС',80],
        trailerPlate: ['Госномер прицепа',40], driverTaxId: ['ИИН водителя',24], deliveryPeriod: ['Срок доставки, календарные дни',50],
        carrierDetails: ['Дополнительные реквизиты перевозчика',500]};
    const wordFields = {
        INVOICE: {paymentNotice: ['Примечание к оплате', 1000], buyerAddress: ['Адрес покупателя', 300],
            beneficiaryBank: ['Банк бенефициара', 150], iban: ['ИИК', 42], bic: ['БИК', 11], kbe: ['КБе', 3], knp: ['КНП', 4],
            signer: ['ФИО исполнителя', 150]},
        REQUEST: {customerEmail: ['Email заказчика', 150], loadPhone: ['Телефон погрузки', 40], unloadPhone: ['Телефон выгрузки', 40],
            cargoPlaces: ['Количество мест', 40], cargoWeight: ['Вес, т', 40], cargoVolume: ['Объём, м³', 40],
            paymentTerms: ['Условия оплаты', 1000], extraTerms: ['Дополнительные условия', 3500],
            duties: ['Права и обязанности сторон', 3500], liability: ['Ответственность сторон', 3500],
            settlementTerms: ['Порядок расчётов', 3500], otherTerms: ['Прочие условия', 3500],
            carrierSigner: ['ФИО директора перевозчика', 150], customerSigner: ['ФИО директора заказчика', 150]},
        RETURN: {vatAmount: ['Сумма НДС', 40]},
    };
    const fieldMarkup = fields => Object.entries(fields).map(([key, [title, length]]) =>
        length >= 500 ? `<label class="wide">${title}<textarea name="${key}" rows="3" maxlength="${length}"></textarea></label>`
            : input(title, key, key === 'bic' ? company.bic : '', `maxlength="${length}"`)).join('');
    const today = new Intl.DateTimeFormat('sv-SE', {timeZone: 'Asia/Almaty'}).format(new Date());
    dialogForm('Документ Word', `<label>Документ<select name="kind">${Object.entries(kinds).map(([key, title]) =>
        `<option value="${key}">${title}</option>`).join('')}</select></label>`
        + `<label>Наше юрлицо<select name="entityId"><option value="">Заполнить вручную</option>
            ${entities.map(entity => `<option value="${entity.id}">${text(entity.name)}</option>`).join('')}</select></label>`
        + input('Номер документа', 'number', labelOrder(order.id), 'required maxlength="60"') + dateInput('Дата документа', 'date', today)
        + input('Юридическое название компании', 'companyName', company.name, 'required maxlength="150"')
        + input('ИИН/БИН/ИНН компании', 'companyTaxId', '', 'maxlength="24"')
        + input('Адрес компании', 'companyAddress', '', 'maxlength="300"')
        + input('Сумма прописью', 'amountWords', '', 'maxlength="250"')
        + `<div class="wide form-grid" data-document-field="invoice">${input('Договор', 'basis', '', 'maxlength="250"')}
            ${fieldMarkup(wordFields.INVOICE)}</div>
        <div class="wide form-grid" data-document-field="request"><label>Рейс<select name="tripId"><option value="">Выберите рейс</option>${tripOptions}</select></label>
        ${trips.length ? '' : '<p class="wide muted">Чтобы скачать договор-заявку, добавьте рейс.</p>'}
        <details class="wide"><summary>Контакты, реквизиты и условия договора</summary><div class="form-grid">
        ${fieldMarkup(requestFields)}${fieldMarkup(wordFields.REQUEST)}
        <label class="wide">Банковские реквизиты заказчика<textarea name="bankDetails" rows="3" maxlength="500"></textarea></label>
        <label class="wide">Условия перевозки<textarea name="terms" rows="4" maxlength="3500"></textarea></label></div></details></div>
        <div class="wide form-grid" data-document-field="return">
        ${input('Основание', 'basis', '', 'maxlength="250"')}${input('Товар', 'item', order.cargo, 'maxlength="250"')}
        ${input('Количество', 'quantity', '', 'type="number" min="0.01" step="0.001"')}
        ${input('Единица измерения', 'unit', '', 'maxlength="24"')}
        ${input('Цена за единицу', 'unitPrice', '', 'inputmode="decimal" maxlength="16" pattern="[0-9]{1,13}([,.][0-9]{1,2})?"')}
        ${fieldMarkup(wordFields.RETURN)}</div><p class="wide muted small">Данные заказа и рейса подставятся в файл автоматически. Файл можно отредактировать в Word.</p>`, 'Скачать Word', async data => {
        const payload = Object.fromEntries(data);
        delete payload.entityId;
        payload.wordFields = {};
        for (const key of [...Object.keys(wordFields[payload.kind]), 'amountWords', 'item']) {
            if (!data.has(key)) continue;
            payload.wordFields[key] = payload[key];
            delete payload[key];
        }
        if (payload.kind === 'REQUEST') {
            payload.requestFields = {};
            for (const key of Object.keys(requestFields)) {
                payload.requestFields[key] = payload[key];
                delete payload[key];
            }
        }
        payload.date = isoDate(payload.date);
        if (payload.tripId) payload.tripId = Number(payload.tripId);
        if (payload.unitPrice) payload.unitPrice = payload.unitPrice.replace(',', '.');
        const file = await request(`${companyPath()}/orders/${order.id}/documents/word`, 'POST', payload);
        downloadFile(file, `${kinds[payload.kind]} ${labelOrder(order.id)}.docx`);
    });
    const selector = modal.querySelector('[name=kind]');
    const update = () => {
        const active = {invoice: selector.value === 'INVOICE', request: selector.value === 'REQUEST', return: selector.value === 'RETURN'};
        for (const section of modal.querySelectorAll('[data-document-field]')) {
            section.hidden = !active[section.dataset.documentField];
            for (const field of section.querySelectorAll('input, select, textarea')) {
                field.disabled = section.hidden;
                field.required = !section.hidden && ['tripId', 'quantity', 'unit', 'unitPrice'].includes(field.name);
            }
        }
    };
    selector.addEventListener('change', update);
    const fields = modal.querySelector('form').elements;
    const applyEntity = () => {
        const entity = entities.find(item => item.id === Number(fields.entityId.value));
        if (!entity) return;
        fields.companyName.value = entity.name;
        fields.companyTaxId.value = entity.taxId;
        fields.companyAddress.value = entity.legalAddress;
        fields.bankDetails.value = entity.bankDetails;
        const bankLines = entity.bankDetails.split(/\r?\n/);
        const bankField = name => bankLines.find(line => line.toUpperCase().startsWith(name))?.slice(name.length).replace(/^\s*[:–-]?\s*/, '') ?? '';
        fields.beneficiaryBank.value = bankField('БАНК') || (bankLines.length === 1 ? bankLines[0] : '');
        fields.iban.value = bankField('ИИК') || bankField('IBAN');
        fields.bic.value = bankField('БИК') || company.bic || '';
        fields.kbe.value = bankField('КБЕ');
        fields.knp.value = bankField('КНП');
    };
    fields.entityId.addEventListener('change', applyEntity);
    fields.tripId.addEventListener('change', () => {
        const payer = tracking.find(item => item.tripId === Number(fields.tripId.value))?.payerId;
        if (payer) { fields.entityId.value = String(payer); applyEntity(); }
    });
    if (entities.length === 1) {
        fields.entityId.value = String(entities[0].id);
        applyEntity();
    }
    if (trips.length === 1) {
        fields.tripId.value = String(trips[0].id);
        fields.tripId.dispatchEvent(new Event('change'));
    }
    update();
}
