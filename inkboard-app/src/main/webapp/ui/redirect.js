// /ui/ is the old address of the admin UI (it lives at / now): keep the flags and the route.
location.replace(`../${location.search}${location.hash}`);
