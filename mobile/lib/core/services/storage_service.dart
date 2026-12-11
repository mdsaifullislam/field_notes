import 'dart:convert';
import 'dart:math';

import 'package:crypto/crypto.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:hive_flutter/hive_flutter.dart';
import '../constants/api_constants.dart';
import '../../models/customer_model.dart';
import '../../models/site_model.dart';
import '../../models/field_note_model.dart';
import '../../models/user_model.dart';

class StorageService {
  static const String boxCustomers = 'customers_box';
  static const String boxSites = 'sites_box';
  static const String boxNotes = 'notes_box';
  static const String boxSettings = 'settings_box';

  late Box _customersBox;
  late Box _sitesBox;
  late Box _notesBox;
  late Box _settingsBox;

  /// Platform keystore/keychain-backed storage for the auth token.
  /// Hive boxes are NOT encrypted, so secrets must not live in them.
  final FlutterSecureStorage _secureStorage = const FlutterSecureStorage();
  String? _cachedToken;

  Future<void> init() async {
    await Hive.initFlutter();
    _customersBox = await Hive.openBox(boxCustomers);
    _sitesBox = await Hive.openBox(boxSites);
    _notesBox = await Hive.openBox(boxNotes);
    _settingsBox = await Hive.openBox(boxSettings);
    await _migrateSecretsOutOfHive();
  }

  /// One-time migration for installs from before this change:
  /// - moves the auth token from the (unencrypted) settings box into
  ///   secure storage, then deletes the Hive copy;
  /// - converts any plaintext local-user passwords into salted PBKDF2
  ///   verifiers and removes the plaintext.
  Future<void> _migrateSecretsOutOfHive() async {
    _cachedToken = await _secureStorage.read(key: ApiConstants.keyToken);
    final legacyToken = _settingsBox.get(ApiConstants.keyToken) as String?;
    if (legacyToken != null) {
      if (_cachedToken == null || _cachedToken!.isEmpty) {
        _cachedToken = legacyToken;
        await _secureStorage.write(
            key: ApiConstants.keyToken, value: legacyToken);
      }
      await _settingsBox.delete(ApiConstants.keyToken);
    }

    final map = _getLocalUsersMap();
    var changed = false;
    // Username and email keys may hold separate copies of the same record
    // after a Hive round-trip, so convert every entry independently.
    for (final entry in map.entries.toList()) {
      final record = entry.value;
      if (record is Map && record['password'] is String) {
        final mutable = Map<String, dynamic>.from(record);
        final plaintext = mutable.remove('password') as String;
        if (plaintext.isNotEmpty) {
          mutable.addAll(_passwordVerifier(plaintext));
        }
        map[entry.key] = mutable;
        changed = true;
      }
    }
    if (changed) {
      await _settingsBox.put(keyLocalUsers, map);
    }
  }

  // --- Auth & Settings Storage ---

  String getBaseUrl() {
    return _settingsBox.get(ApiConstants.keyBaseUrl, defaultValue: ApiConstants.defaultBaseUrl) as String;
  }

  Future<void> saveBaseUrl(String url) async {
    await _settingsBox.put(ApiConstants.keyBaseUrl, url);
  }

  String? getToken() {
    return _cachedToken;
  }

  Future<void> saveToken(String token) async {
    _cachedToken = token;
    await _secureStorage.write(key: ApiConstants.keyToken, value: token);
  }

  Future<void> removeToken() async {
    _cachedToken = null;
    await _secureStorage.delete(key: ApiConstants.keyToken);
    await _settingsBox.delete(ApiConstants.keyToken);
  }

  UserModel? getUser() {
    final map = _settingsBox.get(ApiConstants.keyUser);
    if (map is Map) {
      return UserModel.fromJson(Map<String, dynamic>.from(map));
    }
    return null;
  }

  Future<void> saveUser(UserModel user) async {
    await _settingsBox.put(ApiConstants.keyUser, user.toJson());
  }

  Future<void> removeUser() async {
    await _settingsBox.delete(ApiConstants.keyUser);
  }

  static const String keyLocalUsers = 'pref_local_users';

  Map<String, dynamic> _getLocalUsersMap() {
    final raw = _settingsBox.get(keyLocalUsers);
    if (raw is Map) {
      return Map<String, dynamic>.from(raw);
    }
    return <String, dynamic>{};
  }

  Future<void> saveLocalUserCredential({
    required String username,
    required String email,
    String? fullName,
    required String password,
    required String id,
  }) async {
    final map = _getLocalUsersMap();
    // Only a salted PBKDF2 verifier is stored — never the password itself.
    final userRecord = {
      'id': id,
      'username': username,
      'email': email,
      'fullName': fullName ?? username,
      ..._passwordVerifier(password),
    };
    map[username.toLowerCase().trim()] = userRecord;
    map[email.toLowerCase().trim()] = userRecord;
    await _settingsBox.put(keyLocalUsers, map);
  }

  Map<String, dynamic>? findLocalUserCredential(String usernameOrEmail) {
    final map = _getLocalUsersMap();
    final val = map[usernameOrEmail.toLowerCase().trim()];
    if (val is Map) {
      return Map<String, dynamic>.from(val);
    }
    return null;
  }

  static const int _pbkdf2Iterations = 60000;

  /// Builds a salted PBKDF2-HMAC-SHA256 verifier for offline login checks.
  Map<String, dynamic> _passwordVerifier(String password) {
    final random = Random.secure();
    final salt = List<int>.generate(16, (_) => random.nextInt(256));
    return {
      'passwordAlgo': 'pbkdf2-sha256',
      'passwordSalt': base64Encode(salt),
      'passwordHash': base64Encode(_pbkdf2(password, salt, _pbkdf2Iterations)),
      'passwordIterations': _pbkdf2Iterations,
    };
  }

  List<int> _pbkdf2(String password, List<int> salt, int iterations) {
    final hmac = Hmac(sha256, utf8.encode(password));
    var block = hmac.convert([...salt, 0, 0, 0, 1]).bytes;
    final result = List<int>.from(block);
    for (var i = 1; i < iterations; i++) {
      block = hmac.convert(block).bytes;
      for (var j = 0; j < result.length; j++) {
        result[j] ^= block[j];
      }
    }
    return result;
  }

  /// Checks [password] against the stored verifier for a local user.
  /// Returns false when no verifier exists (e.g. legacy record scrubbed
  /// without a password) so offline login cannot be bypassed.
  bool verifyLocalUserPassword(String usernameOrEmail, String password) {
    final record = findLocalUserCredential(usernameOrEmail);
    if (record == null) return false;
    final saltB64 = record['passwordSalt'] as String?;
    final hashB64 = record['passwordHash'] as String?;
    if (saltB64 == null || hashB64 == null) return false;
    final iterations =
        (record['passwordIterations'] as num?)?.toInt() ?? _pbkdf2Iterations;
    final candidate = _pbkdf2(password, base64Decode(saltB64), iterations);
    final expected = base64Decode(hashB64);
    if (candidate.length != expected.length) return false;
    var diff = 0;
    for (var i = 0; i < candidate.length; i++) {
      diff |= candidate[i] ^ expected[i];
    }
    return diff == 0;
  }

  String getDefaultNoteStatus() {
    return _settingsBox.get(ApiConstants.keyDefaultNoteStatus, defaultValue: 'Draft') as String;
  }

  Future<void> saveDefaultNoteStatus(String status) async {
    await _settingsBox.put(ApiConstants.keyDefaultNoteStatus, status);
  }

  DateTime? getLastSyncTime() {
    final millis = _settingsBox.get(ApiConstants.keyLastSyncTime);
    if (millis is int) {
      return DateTime.fromMillisecondsSinceEpoch(millis);
    }
    return null;
  }

  Future<void> saveLastSyncTime(DateTime time) async {
    await _settingsBox.put(ApiConstants.keyLastSyncTime, time.millisecondsSinceEpoch);
  }

  // --- Customers Storage ---

  List<CustomerModel> getAllCustomers() {
    return _customersBox.values
        .whereType<Map>()
        .map((m) => CustomerModel.fromMap(m))
        .where((c) => !c.deleted)
        .toList()
      ..sort((a, b) => a.name.toLowerCase().compareTo(b.name.toLowerCase()));
  }

  CustomerModel? getCustomerById(String id) {
    final map = _customersBox.get(id);
    if (map is Map) {
      return CustomerModel.fromMap(map);
    }
    return null;
  }

  Future<void> saveCustomer(CustomerModel customer) async {
    await _customersBox.put(customer.id, customer.toMap());
  }

  Future<void> saveCustomers(List<CustomerModel> customers) async {
    final entries = {for (var c in customers) c.id: c.toMap()};
    await _customersBox.putAll(entries);
  }

  Future<void> deleteCustomer(String id) async {
    final existing = getCustomerById(id);
    if (existing != null) {
      final updated = existing.copyWith(
        deleted: true,
        isSynced: false,
        updatedAt: DateTime.now(),
      );
      await _customersBox.put(id, updated.toMap());

      // Cascade soft delete to sites and notes
      final sites = getSitesByCustomerId(id);
      for (var s in sites) {
        await deleteSite(s.id);
      }
    }
  }

  List<CustomerModel> getUnsyncedCustomers() {
    return _customersBox.values
        .whereType<Map>()
        .map((m) => CustomerModel.fromMap(m))
        .where((c) => !c.isSynced)
        .toList();
  }

  // --- Sites Storage ---

  List<SiteModel> getAllSites() {
    return _sitesBox.values
        .whereType<Map>()
        .map((m) => SiteModel.fromMap(m))
        .where((s) => !s.deleted)
        .toList()
      ..sort((a, b) => a.name.toLowerCase().compareTo(b.name.toLowerCase()));
  }

  List<SiteModel> getSitesByCustomerId(String customerId) {
    return getAllSites().where((s) => s.customerId == customerId).toList();
  }

  SiteModel? getSiteById(String id) {
    final map = _sitesBox.get(id);
    if (map is Map) {
      return SiteModel.fromMap(map);
    }
    return null;
  }

  Future<void> saveSite(SiteModel site) async {
    await _sitesBox.put(site.id, site.toMap());
  }

  Future<void> saveSites(List<SiteModel> sites) async {
    final entries = {for (var s in sites) s.id: s.toMap()};
    await _sitesBox.putAll(entries);
  }

  Future<void> deleteSite(String id) async {
    final existing = getSiteById(id);
    if (existing != null) {
      final updated = existing.copyWith(
        deleted: true,
        isSynced: false,
        updatedAt: DateTime.now(),
      );
      await _sitesBox.put(id, updated.toMap());

      // Cascade soft delete to notes
      final notes = getNotesBySiteId(id);
      for (var n in notes) {
        await deleteNote(n.id);
      }
    }
  }

  List<SiteModel> getUnsyncedSites() {
    return _sitesBox.values
        .whereType<Map>()
        .map((m) => SiteModel.fromMap(m))
        .where((s) => !s.isSynced)
        .toList();
  }

  // --- Field Notes Storage ---

  List<FieldNoteModel> getAllNotes() {
    return _notesBox.values
        .whereType<Map>()
        .map((m) => FieldNoteModel.fromMap(m))
        .where((n) => !n.deleted)
        .toList()
      ..sort((a, b) => b.dateTime.compareTo(a.dateTime));
  }

  List<FieldNoteModel> getNotesBySiteId(String siteId) {
    return getAllNotes().where((n) => n.siteId == siteId).toList();
  }

  FieldNoteModel? getNoteById(String id) {
    final map = _notesBox.get(id);
    if (map is Map) {
      return FieldNoteModel.fromMap(map);
    }
    return null;
  }

  Future<void> saveNote(FieldNoteModel note) async {
    await _notesBox.put(note.id, note.toMap());
  }

  Future<void> saveNotes(List<FieldNoteModel> notes) async {
    final entries = {for (var n in notes) n.id: n.toMap()};
    await _notesBox.putAll(entries);
  }

  Future<void> deleteNote(String id) async {
    final existing = getNoteById(id);
    if (existing != null) {
      final updated = existing.copyWith(
        deleted: true,
        isSynced: false,
        updatedAt: DateTime.now(),
      );
      await _notesBox.put(id, updated.toMap());
    }
  }

  List<FieldNoteModel> getUnsyncedNotes() {
    return _notesBox.values
        .whereType<Map>()
        .map((m) => FieldNoteModel.fromMap(m))
        .where((n) => !n.isSynced)
        .toList();
  }

  // --- Search & Filter Notes Locally (for offline use) ---

  List<FieldNoteModel> searchAndFilterNotes({
    String? query,
    String? status,
    String? siteId,
    String? customerId,
  }) {
    var notes = getAllNotes();

    if (siteId != null && siteId.isNotEmpty) {
      notes = notes.where((n) => n.siteId == siteId).toList();
    }

    if (customerId != null && customerId.isNotEmpty) {
      final customerSites = getSitesByCustomerId(customerId).map((s) => s.id).toSet();
      notes = notes.where((n) => customerSites.contains(n.siteId)).toList();
    }

    if (status != null && status.isNotEmpty && status.toLowerCase() != 'all') {
      notes = notes.where((n) => n.status.toLowerCase() == status.toLowerCase()).toList();
    }

    if (query != null && query.trim().isNotEmpty) {
      final q = query.trim().toLowerCase();
      notes = notes.where((n) {
        final titleMatch = n.title.toLowerCase().contains(q);
        final descMatch = n.description?.toLowerCase().contains(q) ?? false;
        final siteMatch = n.siteName?.toLowerCase().contains(q) ?? false;
        final custMatch = n.customerName?.toLowerCase().contains(q) ?? false;
        return titleMatch || descMatch || siteMatch || custMatch;
      }).toList();
    }

    return notes;
  }

  // --- Clear all data on logout ---

  Future<void> clearUserData() async {
    await _customersBox.clear();
    await _sitesBox.clear();
    await _notesBox.clear();
    await _settingsBox.delete(ApiConstants.keyLastSyncTime);
    await _settingsBox.delete(ApiConstants.keyUser);
    await _settingsBox.delete(keyLocalUsers);
    await removeToken();
  }
}
