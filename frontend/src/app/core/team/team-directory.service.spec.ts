import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { TeamMember } from '../api/team-api';
import { TeamDirectory } from './team-directory.service';

const URL = '/api/v1/team';
const ZINEB = '0190a1b2-0000-7000-8000-000000000001';
const NO_NAME = '0190a1b2-0000-7000-8000-000000000002';
const GONE = '0190a1b2-0000-7000-8000-0000000000ff';

const MEMBERS: TeamMember[] = [
  { id: ZINEB, fullName: 'Zineb Manager', status: 'ACTIVE' },
  { id: NO_NAME, fullName: null, status: 'INVITED' },
];

describe('TeamDirectory', () => {
  let team: TeamDirectory;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    team = TestBed.inject(TeamDirectory);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('loads GET /api/v1/team once per session, parallel calls shared', async () => {
    const first = team.load();
    const second = team.load();
    const req = http.expectOne(URL);
    expect(req.request.method).toBe('GET');
    req.flush(MEMBERS);
    await Promise.all([first, second]);

    await team.load();
    http.expectNone(URL);
    expect(team.state()).toBe('ready');
    expect(team.members()).toEqual(MEMBERS);
  });

  it('loads again on demand after an error, without rejecting', async () => {
    const failed = team.load();
    http.expectOne(URL).flush('boom', { status: 500, statusText: 'Server Error' });
    await expect(failed).resolves.toBeUndefined();
    expect(team.state()).toBe('error');
    expect(team.label(ZINEB)).toEqual({ kind: 'none' });

    const retried = team.load();
    http.expectOne(URL).flush(MEMBERS);
    await retried;
    expect(team.state()).toBe('ready');
  });

  it('labels an owner: name, unknown user, or none', async () => {
    const done = team.load();
    http.expectOne(URL).flush(MEMBERS);
    await done;

    expect(team.label(ZINEB)).toEqual({ kind: 'name', name: 'Zineb Manager' });
    // Utilisateur desactive : absent de l'annuaire.
    expect(team.label(GONE)).toEqual({ kind: 'unknown' });
    // Nom vide, ou aucun responsable.
    expect(team.label(NO_NAME)).toEqual({ kind: 'none' });
    expect(team.label(null)).toEqual({ kind: 'none' });
    expect(team.has(ZINEB)).toBe(true);
    expect(team.has(GONE)).toBe(false);
  });
});
