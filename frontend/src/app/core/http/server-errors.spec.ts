import { HttpErrorResponse } from '@angular/common/http';
import { FormArray, FormControl, FormGroup, Validators } from '@angular/forms';
import { applyServerErrors, serverFieldErrors, validationKey } from './server-errors';

function validationFailed(errors?: unknown): HttpErrorResponse {
  const body: Record<string, unknown> = {
    type: 'urn:agencysuite:problem:validation-failed',
    title: 'Données invalides',
    detail: 'Un ou plusieurs champs sont manquants ou invalides.',
  };
  if (errors !== undefined) {
    body['errors'] = errors;
  }
  return new HttpErrorResponse({ error: body, status: 400 });
}

function form() {
  return new FormGroup({
    phone: new FormControl('0612', Validators.maxLength(30)),
    email: new FormControl(''),
    name: new FormGroup({ fr: new FormControl('Nom'), ar: new FormControl('') }),
    amount: new FormControl('1e3'),
    contacts: new FormArray([
      new FormGroup({ email: new FormControl('ok@example.test') }),
      new FormGroup({ email: new FormControl('pas-un-email') }),
    ]),
    locked: new FormControl({ value: 'x', disabled: true }),
  });
}

describe('server errors', () => {
  it('sets the server code on the control and marks it touched', () => {
    const f = form();

    const unattached = applyServerErrors(
      f,
      validationFailed([{ field: 'phone', code: 'INVALID_PHONE' }]),
    );

    expect(unattached).toEqual([]);
    expect(f.controls.phone.errors).toEqual({ server: 'INVALID_PHONE' });
    expect(f.controls.phone.touched).toBe(true);
    expect(f.invalid).toBe(true);
    expect(f.controls.email.touched).toBe(false);
  });

  it('finds nested paths, including list indexes', () => {
    const f = form();

    const unattached = applyServerErrors(
      f,
      validationFailed([
        { field: 'name.fr', code: 'TOO_LONG' },
        { field: 'contacts[1].email', code: 'INVALID_EMAIL' },
      ]),
    );

    expect(unattached).toEqual([]);
    expect(f.controls.name.controls.fr.getError('server')).toBe('TOO_LONG');
    expect(f.controls.contacts.at(1).controls.email.getError('server')).toBe('INVALID_EMAIL');
    expect(f.controls.contacts.at(0).controls.email.errors).toBeNull();
  });

  it('follows the field map when the JSON path differs from the form', () => {
    const f = form();

    applyServerErrors(f, validationFailed([{ field: 'purchase.amount', code: 'INVALID_FORMAT' }]), {
      'purchase.amount': 'amount',
    });

    expect(f.controls.amount.getError('server')).toBe('INVALID_FORMAT');
  });

  it('returns the errors without a field, on an unknown field or on a disabled control', () => {
    const f = form();
    const errors = [
      { field: null, code: 'INVALID' },
      { field: 'version', code: 'REQUIRED' },
      { field: 'locked', code: 'INVALID' },
      { field: 'phone', code: 'INVALID_PHONE' },
    ];

    expect(applyServerErrors(f, validationFailed(errors))).toEqual(errors.slice(0, 3));
    expect(f.controls.phone.getError('server')).toBe('INVALID_PHONE');
  });

  it('gives null when the response has no field errors', () => {
    const f = form();

    expect(applyServerErrors(f, validationFailed())).toBeNull();
    expect(applyServerErrors(f, validationFailed([]))).toBeNull();
    expect(applyServerErrors(f, new HttpErrorResponse({ status: 500 }))).toBeNull();
    expect(applyServerErrors(f, new Error('network'))).toBeNull();
    expect(f.valid).toBe(true);
  });

  it('keeps a malformed entry as an error without a field', () => {
    expect(
      serverFieldErrors(validationFailed([{ field: 3 }, 'phone', { field: '', code: 'X' }])),
    ).toEqual([
      { field: null, code: 'INVALID' },
      { field: null, code: 'INVALID' },
      { field: null, code: 'X' },
    ]);
  });

  it('clears the server error as soon as the field is modified', () => {
    const f = form();
    applyServerErrors(f, validationFailed([{ field: 'phone', code: 'INVALID_PHONE' }]));

    f.controls.phone.setValue('0661000000');

    expect(f.controls.phone.errors).toBeNull();
    expect(f.valid).toBe(true);
  });

  it('clears a server error on a group when one of its fields is modified', () => {
    const f = form();
    applyServerErrors(f, validationFailed([{ field: 'name', code: 'INVALID_LOCALIZED_TEXT' }]));
    expect(f.controls.name.getError('server')).toBe('INVALID_LOCALIZED_TEXT');

    f.controls.name.controls.ar.setValue('اسم');

    expect(f.controls.name.errors).toBeNull();
  });

  it('translates each known code and falls back to the generic message', () => {
    expect(validationKey('INVALID_PHONE')).toBe('common.validation.INVALID_PHONE');
    expect(validationKey('OUT_OF_RANGE')).toBe('common.validation.OUT_OF_RANGE');
    expect(validationKey('NEW_CODE')).toBe('common.validation.INVALID');
    expect(validationKey('__proto__')).toBe('common.validation.INVALID');
    expect(validationKey(undefined)).toBe('common.validation.INVALID');
  });
});
