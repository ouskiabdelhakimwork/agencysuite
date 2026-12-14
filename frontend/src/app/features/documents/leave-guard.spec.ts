import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { LeavesWithUploads, leaveWithUploads, proceedIfMayLeave } from './leave-guard';

type Answer = boolean | Promise<boolean>;

@Component({ template: '' })
class Screen implements LeavesWithUploads {
  static answer: Answer = true;
  static asked = 0;

  confirmLeave(): Answer {
    Screen.asked++;
    return Screen.answer;
  }
}

@Component({ template: '' })
class Elsewhere {}

const pause = () => new Promise((resolve) => setTimeout(resolve));

describe('leaveWithUploads (exit guard of the Documents screens)', () => {
  let harness: RouterTestingHarness;
  let router: Router;

  beforeEach(async () => {
    Screen.answer = true;
    Screen.asked = 0;
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          { path: 'documents', component: Screen, canDeactivate: [leaveWithUploads] },
          { path: 'elsewhere', component: Elsewhere },
        ]),
      ],
    });
    router = TestBed.inject(Router);
    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/documents');
  });

  it('lets the user go when nothing is being uploaded: one question to the screen, the navigation goes on', async () => {
    const done = await router.navigateByUrl('/elsewhere');

    expect(done).toBe(true);
    expect(router.url).toBe('/elsewhere');
    expect(Screen.asked).toBe(1);
  });

  it('keeps the user on the screen when they refuse to leave', async () => {
    Screen.answer = false;

    const done = await router.navigateByUrl('/elsewhere');

    expect(done).toBe(false);
    expect(router.url).toBe('/documents');
  });

  it('waits for the answer of the dialog, then goes when the user confirms', async () => {
    let confirm!: (leave: boolean) => void;
    Screen.answer = new Promise<boolean>((resolve) => (confirm = resolve));

    const navigation = router.navigateByUrl('/elsewhere');
    await pause();
    // Tant que l'utilisateur n'a pas repondu, on est toujours sur l'ecran
    expect(router.url).toBe('/documents');

    confirm(true);
    expect(await navigation).toBe(true);
    expect(router.url).toBe('/elsewhere');
  });

  it('stays when the dialog is answered « Rester ici »', async () => {
    let confirm!: (leave: boolean) => void;
    Screen.answer = new Promise<boolean>((resolve) => (confirm = resolve));

    const navigation = router.navigateByUrl('/elsewhere');
    await pause();
    confirm(false);

    expect(await navigation).toBe(false);
    expect(router.url).toBe('/documents');
  });

  it('lets the router go when the route has no active screen (the router gives null)', () => {
    const guard = leaveWithUploads as unknown as (component: null) => Answer;

    expect(guard(null)).toBe(true);
  });
});

describe('proceedIfMayLeave (leaving the Documents tab of a record)', () => {
  const screen = (answer: Answer): LeavesWithUploads => ({ confirmLeave: () => answer });

  it('proceeds at once, synchronously, when there is no screen (tab not displayed)', () => {
    const proceed = vi.fn();

    proceedIfMayLeave(undefined, proceed);

    expect(proceed).toHaveBeenCalledTimes(1);
  });

  it('proceeds at once when nothing is being uploaded', () => {
    const proceed = vi.fn();

    proceedIfMayLeave(screen(true), proceed);

    expect(proceed).toHaveBeenCalledTimes(1);
  });

  it('does not proceed when the answer is no', async () => {
    const proceed = vi.fn();

    proceedIfMayLeave(screen(false), proceed);
    proceedIfMayLeave(screen(Promise.resolve(false)), proceed);
    await pause();

    expect(proceed).not.toHaveBeenCalled();
  });

  it('proceeds only once the user has confirmed', async () => {
    const proceed = vi.fn();
    let confirm!: (leave: boolean) => void;

    proceedIfMayLeave(screen(new Promise<boolean>((resolve) => (confirm = resolve))), proceed);
    expect(proceed).not.toHaveBeenCalled();

    confirm(true);
    await pause();

    expect(proceed).toHaveBeenCalledTimes(1);
  });
});
