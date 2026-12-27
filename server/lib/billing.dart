part of 'service.dart';

bool validWebhook(List<int> raw, String header, String secret, int time) {
  final parts = header.split(',');
  final stamp = int.tryParse(
    parts.where((s) => s.startsWith('t=')).firstOrNull?.substring(2) ?? '',
  );
  if (stamp == null || secret.isEmpty || (time - stamp).abs() > 300)
    return false;
  final signature = Hmac(
    sha256,
    utf8.encode(secret),
  ).convert([...utf8.encode('$stamp.'), ...raw]).toString();
  for (final part in parts.where(
    (s) => s.startsWith('v1=') && s.length == 67,
  )) {
    var mismatch = 0;
    for (int i = 0; i < 64; i++) {
      mismatch |= signature.codeUnitAt(i) ^ part.codeUnitAt(i + 3);
    }
    if (mismatch == 0) return true;
  }
  return false;
}

class Billing {
  final String origin, secret, hook;
  final bool live, demo;
  final Json prices;
  final Future<Json> Function(http.Request)? transport;
  Billing(this.origin, this.demo, Map<String, String> env, {this.transport})
    : secret = env['MOBIMARKT_STRIPE_SECRET_KEY'] ?? '',
      hook = env['MOBIMARKT_STRIPE_WEBHOOK_SECRET'] ?? '',
      live = env['MOBIMARKT_STRIPE_LIVE'] == '1',
      prices = jsonDecode(env['MOBIMARKT_STRIPE_PRICES'] ?? '{}');
  bool get enabled =>
      !demo &&
      origin.startsWith('https://') &&
      hook.isNotEmpty &&
      prices.isNotEmpty &&
      secret.startsWith(live ? 'sk_live_' : 'sk_test_');
  Json get pricing => {
    'testMode': !live,
    'checkout': enabled,
    'available': enabled ? prices.keys.toList() : [],
    'prices': products['prices'],
  };
  int amount(String sku) {
    final parts = sku.split('.');
    check(
      parts.length == 3 &&
          ['solo', 'team'].contains(parts.first) &&
          ['month', 'year'].contains(parts[1]),
      422,
      'INVALID_PRICE',
    );
    final market = lookup(products['prices'], 'currency', parts.last);
    check(market != null, 422, 'INVALID_PRICE');
    return market!['${parts.first}${parts[1] == 'month' ? 'Month' : 'Year'}'];
  }

  Future<Json> stripe(
    String path, {
    Map<String, String>? form,
    String? key,
  }) async {
    check(enabled, 503, 'BILLING_NOT_CONFIGURED');
    final req = http.Request(
      form == null ? 'GET' : 'POST',
      Uri.https('api.stripe.com', '/v1/$path'),
    )..followRedirects = false;
    req.headers['Authorization'] = 'Bearer $secret';
    if (key != null) req.headers['Idempotency-Key'] = key;
    if (form != null) req.bodyFields = form;
    return transport != null ? await transport!(req) : await remoteJson(req);
  }

  Future<Response> account(
    TxSession tx,
    Json w,
    Json actor,
    String email,
    String path,
    Request req,
    Json body,
  ) async {
    final uid = w['id'];
    final current = await sql(
      tx,
      r'SELECT plan,cadence,currency,status,customer_id FROM billing_workspaces WHERE org_id=$1',
      [uid],
    );
    final row = current.firstOrNull;
    if (path == '/billing' && req.method == 'GET')
      return jsonResponse({
        ...pricing,
        'plan': row?[0] ?? 'free',
        'cadence': row?[1],
        'currency': row?[2],
        'status': row?[3] ?? 'none',
        'portal': row?[4] != null,
      });
    check(
      actor['role'] == 'OWNER' && w['demo'] == false && req.method == 'POST',
      403,
      'OWNER_REQUIRED',
    );
    check(enabled, 503, 'BILLING_NOT_CONFIGURED');
    final back = '$origin/workspace';
    if (path == '/billing/portal') {
      check(row?[4] != null, 409, 'NO_CUSTOMER');
      final portal = await stripe(
        'billing_portal/sessions',
        form: {'customer': row![4] as String, 'return_url': back},
      );
      check(
        portal['url'].startsWith('https://billing.stripe.com/'),
        502,
        'PORTAL_URL',
      );
      return jsonResponse({'url': portal['url']});
    }
    check(path == '/billing/checkout', 404, 'NOT_FOUND');
    check(
      ![
        'active',
        'trialing',
        'past_due',
        'unpaid',
        'paused',
        'incomplete',
      ].contains(row?[3]),
      409,
      'ALREADY_SUBSCRIBED',
    );
    final sku = '${body['plan']}.${body['cadence']}.${body['currency']}';
    final price = prices[sku];
    check(
      price is String && RegExp(r'^price_[a-zA-Z0-9]+$').hasMatch(price),
      422,
      'UNKNOWN_PRICE',
    );
    final pending = await sql(
      tx,
      r'SELECT attempt,url FROM workspace_billing_checkout WHERE org_id=$1 AND expires>now()',
      [uid],
    );
    if (pending.isNotEmpty) {
      check(
        (pending.first[0] as String).startsWith('$sku:'),
        409,
        'CHECKOUT_PENDING',
      );
      if (pending.first[1] != null)
        return jsonResponse({'url': pending.first[1]});
    }
    final info = await stripe('prices/$price');
    check(
      info['active'] == true &&
          info['currency'].toUpperCase() == body['currency'] &&
          info['recurring']?['interval'] == body['cadence'] &&
          info['unit_amount'] == amount(sku) &&
          info['livemode'] == live,
      503,
      'PRICE_MISMATCH',
    );
    final attempt = pending.isEmpty
        ? '$sku:${DateTime.now().millisecondsSinceEpoch ~/ 1800000}'
        : pending.first[0];
    final data = await stripe(
      'checkout/sessions',
      key: '$uid:$attempt',
      form: {
        'mode': 'subscription',
        'line_items[0][price]': price,
        'line_items[0][quantity]': '1',
        'success_url': back,
        'cancel_url': back,
        if (row?[4] != null)
          'customer': row![4] as String
        else
          'customer_email': email,
        for (final prefix in ['metadata', 'subscription_data[metadata]']) ...{
          '$prefix[workspace]': uid,
          '$prefix[sku]': sku,
        },
      },
    );
    check(
      data['url'].startsWith('https://checkout.stripe.com/'),
      502,
      'CHECKOUT_URL',
    );
    await sql(
      tx,
      r"""INSERT INTO workspace_billing_checkout(org_id,attempt,url,expires) VALUES($1,$2,$3,now()+interval '30 minutes') ON CONFLICT(org_id) DO UPDATE SET attempt=EXCLUDED.attempt,url=EXCLUDED.url,expires=EXCLUDED.expires""",
      [uid, attempt, data['url']],
    );
    return jsonResponse({'url': data['url']});
  }

  Future<Response> webhook(Pool db, Request r) async {
    check(enabled && r.method == 'POST', 503, 'BILLING_NOT_CONFIGURED');
    final raw = <int>[];
    await for (final c in r.read()) {
      check(raw.length + c.length <= 1024 * 1024, 413, 'LIMIT');
      raw.addAll(c);
    }
    check(
      validWebhook(
        raw,
        r.headers['stripe-signature'] ?? '',
        hook,
        DateTime.now().millisecondsSinceEpoch ~/ 1000,
      ),
      400,
      'WEBHOOK_SIGNATURE',
    );
    final event = jsonDecode(utf8.decode(raw));
    check(
      event['livemode'] == live &&
          RegExp(r'^evt_[a-zA-Z0-9]+$').hasMatch(event['id']),
      400,
      'EVENT',
    );
    final type = event['type'];
    final ok = jsonResponse({'received': true});
    if (![
      'checkout.session.completed',
      'customer.subscription.created',
      'customer.subscription.updated',
      'customer.subscription.deleted',
    ].contains(type))
      return ok;
    final item = event['data']['object'];
    final subscription = type == 'checkout.session.completed'
        ? item['subscription']
        : item['id'];
    if (subscription is! String ||
        !RegExp(r'^sub_[a-zA-Z0-9]+$').hasMatch(subscription))
      return ok;
    final sub = await stripe('subscriptions/$subscription');
    final uid = sub['metadata']?['workspace'], sku = sub['metadata']?['sku'];
    if (uid == null || sku == null) return ok;
    final product = (sub['items']['data'] as List).singleOrNull?['price'],
        customer = sub['customer'];
    check(
      product != null &&
          prices[sku] != null &&
          product['id'] == prices[sku] &&
          product['unit_amount'] == amount(sku) &&
          sub['livemode'] == live &&
          RegExp(r'^cus_[a-zA-Z0-9]+$').hasMatch(customer),
      409,
      'INVALID_SUBSCRIPTION',
    );
    await db.runTx((tx) async {
      final w = await load(tx, uid, true);
      check(w['demo'] == false, 403, 'DEMO');
      if ((await sql(
        tx,
        r'INSERT INTO billing_events(event_id) VALUES($1) ON CONFLICT DO NOTHING RETURNING event_id',
        [event['id']],
      )).isEmpty)
        return;
      final prior = await sql(
        tx,
        r'SELECT customer_id,subscription_id,status FROM billing_workspaces WHERE org_id=$1',
        [uid],
      );
      check(
        prior.isEmpty ||
            prior.first[0] == customer &&
                (prior.first[1] == subscription ||
                    [
                      'canceled',
                      'incomplete_expired',
                    ].contains(prior.first[2])),
        409,
        'BILLING_BINDING',
      );
      final parts = sku.split('.');
      await sql(
        tx,
        r"""INSERT INTO billing_workspaces VALUES($1,$2,$3,$4,$5,$6,$7,$8,now()) ON CONFLICT(org_id) DO UPDATE SET customer_id=EXCLUDED.customer_id,subscription_id=EXCLUDED.subscription_id,price_id=EXCLUDED.price_id,plan=EXCLUDED.plan,currency=EXCLUDED.currency,cadence=EXCLUDED.cadence,status=EXCLUDED.status,updated_at=now()""",
        [
          uid,
          customer,
          subscription,
          product['id'],
          parts[0],
          parts[2],
          parts[1],
          sub['status'],
        ],
      );
      await sql(tx, r'DELETE FROM workspace_billing_checkout WHERE org_id=$1', [
        uid,
      ]);
    });
    return ok;
  }
}
