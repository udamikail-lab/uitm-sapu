package com.uitmsapu.app;

import com.google.android.gms.tasks.Task;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.android.gms.tasks.TaskCompletionSource;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Firestore boundary for shared requests and participant-only conversations. */
public final class CloudStore {
    private final FirebaseFirestore firestore = FirebaseFirestore.getInstance();
    private static final String WALLET_API = "https://sapu-wallet-api-zqwcz6ltiq-as.a.run.app";
    private static final ExecutorService API_WORKER = Executors.newCachedThreadPool();
    private String uid() { return FirebaseAuth.getInstance().getUid(); }
    private com.google.firebase.firestore.CollectionReference jobs() { return firestore.collection("jobs"); }

    public Task<Void> saveProfile(String name, String role) {
        Map<String,Object> profile = new HashMap<>();
        profile.put("name", name); profile.put("role", role);
        return firestore.collection("users").document(uid()).set(profile, com.google.firebase.firestore.SetOptions.merge());
    }
    public Task<Void> saveDetails(String campus, String faculty, String vehicle, String plate, String photo, String vehicleType) {
        Map<String,Object> details = new HashMap<>();
        details.put("campus", campus); details.put("faculty", faculty);
        details.put("vehicle", vehicle); details.put("plate", plate); details.put("photo", photo); details.put("vehicleType", vehicleType);
        return firestore.collection("users").document(uid()).update(details);
    }
    public Task<Void> setOnline(boolean online) {
        return firestore.collection("users").document(uid()).update("online", online);
    }
    public void getOnline(com.google.android.gms.tasks.OnSuccessListener<DocumentSnapshot> success,
                          com.google.android.gms.tasks.OnFailureListener failure) {
        firestore.collection("users").document(uid()).get().addOnSuccessListener(success).addOnFailureListener(failure);
    }
    public Task<com.google.firebase.firestore.DocumentReference> createJob(String type, String name, String pickup,
            String destination, String item, int quantity, int passengers, int fare,
            com.google.firebase.firestore.GeoPoint pickupPoint, com.google.firebase.firestore.GeoPoint destinationPoint, String requiredVehicle, long scheduledAtMillis,
            List<ShopperItem> shopperItems) {
        Map<String,Object> data = new HashMap<>();
        data.put("type", type); data.put("requiredVehicle", requiredVehicle); data.put("ownerId", uid()); data.put("ownerName", name);
        data.put("pickup", pickup); data.put("destination", destination); data.put("item", item);
        if (pickupPoint != null && destinationPoint != null) {
            data.put("pickupPoint", pickupPoint); data.put("destinationPoint", destinationPoint);
        }
        data.put("quantity", quantity); data.put("passengers", passengers); data.put("fare", fare);
        data.put("status", "OPEN"); data.put("driverId", ""); data.put("participants", Arrays.asList(uid()));
        data.put("paymentMethod", "WALLET"); data.put("walletHeldSen", 0); data.put("walletStatus", "PENDING");
        data.put("createdAt", FieldValue.serverTimestamp());
        if (scheduledAtMillis > 0) data.put("scheduledAt", new com.google.firebase.Timestamp(new java.util.Date(scheduledAtMillis)));
        if ("shopper".equals(type) && (shopperItems == null || shopperItems.isEmpty() || shopperItems.size() > 15))
            throw new IllegalArgumentException("A shopper job needs 1 to 15 items.");
        return firestore.collection("users").document(uid()).get().continueWithTask(profileTask -> {
            if (!profileTask.isSuccessful()) throw profileTask.getException();
            String campus = profileTask.getResult().getString("campus");
            if (campus == null || campus.trim().isEmpty())
                throw new IllegalStateException("Save your campus in Profile before booking.");
            data.put("ownerCampus", campus.trim());
            if ("shopper".equals(type)) {
                data.put("itemCount", shopperItems.size());
                data.put("itemsTotalSen", -1);
                com.google.firebase.firestore.DocumentReference ref = jobs().document();
                com.google.firebase.firestore.WriteBatch batch = firestore.batch();
                batch.set(ref, data);
                for (ShopperItem itemRow : shopperItems) {
                    Map<String,Object> row = new HashMap<>();
                    row.put("name", itemRow.name); row.put("quantity", itemRow.quantity); row.put("position", itemRow.position);
                    row.put("purchased", false);
                    batch.set(ref.collection("items").document("item_" + itemRow.position), row);
                }
                return batch.commit().continueWith(task -> {
                    if (!task.isSuccessful()) throw task.getException();
                    return ref;
                });
            }
            if (!"ride".equals(type)) return jobs().add(data);
            final String owner = uid();
            com.google.firebase.firestore.DocumentReference ref = jobs().document();
            com.google.firebase.firestore.DocumentReference lock = firestore.collection("rideReservations").document(owner);
            return firestore.runTransaction(transaction -> {
                DocumentSnapshot reservation = transaction.get(lock);
                for (String key : new String[]{"jobId", "legacyJobId"}) {
                    String existing = reservation.getString(key);
                    if (existing == null || existing.isEmpty()) continue;
                    DocumentSnapshot previous = transaction.get(jobs().document(existing));
                    String status = previous.getString("status");
                    if (previous.exists() && !"COMPLETED".equals(status) && !"CANCELLED".equals(status))
                        throw new IllegalStateException("You already have an unfinished ride.");
                }
                transaction.set(ref, data);
                Map<String,Object> pointer = new HashMap<>(); pointer.put("jobId", ref.getId());
                transaction.set(lock, pointer);
                return ref;
            });
        });
    }
    public ListenerRegistration listenMine(com.google.firebase.firestore.EventListener<com.google.firebase.firestore.QuerySnapshot> listener) {
        return jobs().whereArrayContains("participants", uid()).addSnapshotListener(listener);
    }
    public ListenerRegistration listenOpen(com.google.firebase.firestore.EventListener<com.google.firebase.firestore.QuerySnapshot> listener) {
        return jobs().whereEqualTo("status", "OPEN").addSnapshotListener(listener);
    }
    public Task<List<ShopperItem>> getShopperItems(String jobId) {
        return jobs().document(jobId).collection("items").orderBy("position").get().continueWith(task -> {
            if (!task.isSuccessful()) throw task.getException();
            List<ShopperItem> result = new ArrayList<>();
            for (DocumentSnapshot document : task.getResult().getDocuments()) {
                Long quantity = document.getLong("quantity"), position = document.getLong("position");
                result.add(new ShopperItem(document.getId(), document.getString("name"),
                        quantity == null ? 1 : quantity.intValue(), position == null ? result.size() : position.intValue(),
                        Boolean.TRUE.equals(document.getBoolean("purchased"))));
            }
            return result;
        });
    }
    public Task<Void> updateShopperItemsTotal(String jobId, int totalCents) {
        if (totalCents < 0 || totalCents > 10_000_000)
            return com.google.android.gms.tasks.Tasks.forException(new IllegalArgumentException("Item total is out of range."));
        Map<String,Object> body = new HashMap<>(); body.put("action", "shopper-total"); body.put("jobId", jobId); body.put("totalSen", totalCents);
        return walletApi(body);
    }
    public Task<Void> setShopperItemPurchased(String jobId, String itemId, boolean purchased) {
        if (jobId == null || jobId.isEmpty() || itemId == null || itemId.isEmpty())
            return com.google.android.gms.tasks.Tasks.forException(new IllegalArgumentException("Shopper item is missing."));
        return jobs().document(jobId).collection("items").document(itemId).update("purchased", purchased);
    }
    public Task<Void> accept(String jobId) {
        Map<String,Object> body = new HashMap<>(); body.put("action", "accept"); body.put("jobId", jobId);
        return walletApi(body);
    }
    public Task<Void> changeJobStatus(String jobId, String expected, String next) {
        Map<String,Object> body = new HashMap<>(); body.put("action", "status"); body.put("jobId", jobId); body.put("next", next);
        return walletApi(body);
    }

    public ListenerRegistration listenWallet(com.google.firebase.firestore.EventListener<DocumentSnapshot> listener) {
        return firestore.collection("wallets").document(uid()).addSnapshotListener(listener);
    }
    public ListenerRegistration listenWalletTransactions(com.google.firebase.firestore.EventListener<com.google.firebase.firestore.QuerySnapshot> listener) {
        return firestore.collection("wallets").document(uid()).collection("transactions")
                .orderBy("createdAt", com.google.firebase.firestore.Query.Direction.DESCENDING).limit(20).addSnapshotListener(listener);
    }
    public Task<Void> topUp(int amountSen, String method) {
        if (amountSen < 100 || amountSen > 500000)
            return com.google.android.gms.tasks.Tasks.forException(new IllegalArgumentException("Top-up must be from RM1.00 to RM5,000.00."));
        Map<String,Object> body = new HashMap<>(); body.put("action", "topup"); body.put("amountSen", amountSen); body.put("method", method);
        return walletApi(body);
    }

    public Task<Void> withdraw(int amountSen, String source) {
        Map<String,Object> body = new HashMap<>();
        body.put("action", "withdraw"); body.put("amountSen", amountSen); body.put("source", source);
        return walletApi(body);
    }

    public Task<Void> feedback(String action, String jobId, Object value) {
        Map<String,Object> body = new HashMap<>();
        body.put("action", action); body.put("jobId", jobId);
        body.put("rate".equals(action) ? "stars" : "report".equals(action) ? "reason" : "image", value);
        return walletApi(body);
    }
    public Task<DocumentSnapshot> driverRating(String uid) {
        return firestore.collection("driverRatings").document(uid).get();
    }
    public Task<DocumentSnapshot> deliveryProof(String jobId) {
        return jobs().document(jobId).collection("proof").document("delivery").get();
    }
    private Task<Void> walletApi(Map<String,Object> payload) {
        TaskCompletionSource<Void> result = new TaskCompletionSource<>();
        com.google.firebase.auth.FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) { result.setException(new SecurityException("Sign in required.")); return result.getTask(); }
        user.getIdToken(false).addOnSuccessListener(token -> API_WORKER.execute(() -> {
            java.net.HttpURLConnection connection = null;
            try {
                connection = (java.net.HttpURLConnection) new java.net.URL(WALLET_API).openConnection();
                connection.setRequestMethod("POST"); connection.setConnectTimeout(15000); connection.setReadTimeout(30000);
                connection.setDoOutput(true); connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setRequestProperty("Authorization", "Bearer " + token.getToken());
                org.json.JSONObject json = new org.json.JSONObject(payload);
                try (java.io.OutputStream stream = connection.getOutputStream()) {
                    stream.write(json.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                int status = connection.getResponseCode();
                java.io.InputStream stream = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
                String response = "";
                if (stream != null) try (java.io.InputStream input = stream) {
                    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                    byte[] buffer = new byte[4096];
                    int count;
                    while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count);
                    response = new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
                }
                if (status >= 200 && status < 300) result.setResult(null);
                else {
                    String message = "Wallet service failed. Try again.";
                    try { message = new org.json.JSONObject(response).optString("error", message); } catch (org.json.JSONException ignored) {}
                    result.setException(new IllegalStateException(message));
                }
            } catch (Exception error) {
                result.setException(new IllegalStateException("Could not reach the wallet service. Check your connection and try again.", error));
            } finally { if (connection != null) connection.disconnect(); }
        })).addOnFailureListener(result::setException);
        return result.getTask();
    }

    public static final class ShopperItem {
        public final String id;
        public final String name;
        public final int quantity;
        public final int position;
        public final boolean purchased;
        public ShopperItem(String name, int quantity, int position) { this(null, name, quantity, position, false); }
        private ShopperItem(String id, String name, int quantity, int position, boolean purchased) {
            this.id = id; this.name = name; this.quantity = quantity; this.position = position; this.purchased = purchased;
        }
    }

    public ListenerRegistration listenMessages(String jobId, com.google.firebase.firestore.EventListener<com.google.firebase.firestore.QuerySnapshot> listener) {
        return jobs().document(jobId).collection("messages").orderBy("createdAt").addSnapshotListener(listener);
    }
    public ListenerRegistration listenLatestMessage(String jobId, com.google.firebase.firestore.EventListener<com.google.firebase.firestore.QuerySnapshot> listener) {
        return jobs().document(jobId).collection("messages")
                .orderBy("createdAt", com.google.firebase.firestore.Query.Direction.DESCENDING).limit(1).addSnapshotListener(listener);
    }
    public Task<com.google.firebase.firestore.DocumentReference> sendMessage(String jobId, String text) {
        Map<String,Object> message = new HashMap<>();
        message.put("senderId", uid()); message.put("body", text); message.put("createdAt", FieldValue.serverTimestamp());
        return jobs().document(jobId).collection("messages").add(message);
    }
    public Task<Void> deleteMessage(String jobId, String messageId, String imagePath) {
        String sender = uid();
        if (sender == null) return com.google.android.gms.tasks.Tasks.forException(new SecurityException("Sign in required"));
        if (imagePath != null && !imagePath.isEmpty()) {
            String expectedPath = "jobs/" + jobId + "/images/" + sender + "/" + messageId;
            if (!expectedPath.equals(imagePath)) {
                return com.google.android.gms.tasks.Tasks.forException(new SecurityException("Photo path does not match message"));
            }
        }
        com.google.firebase.firestore.DocumentReference message = jobs().document(jobId).collection("messages").document(messageId);
        return message.delete().addOnSuccessListener(unused -> {
            if (imagePath == null || imagePath.isEmpty()) return;
            com.google.firebase.storage.FirebaseStorage.getInstance("gs://project-902f6557-8d22-4197-aa6.firebasestorage.app")
                    .getReference().child(imagePath).delete()
                    .addOnFailureListener(error -> android.util.Log.w("CloudStore", "Chat photo cleanup failed", error));
        });
    }
    public Task<Void> sendPhoto(String jobId, byte[] jpeg) {
        String sender = uid();
        com.google.firebase.firestore.DocumentReference messageRef = jobs().document(jobId).collection("messages").document();
        String path = "jobs/" + jobId + "/images/" + sender + "/" + messageRef.getId();
        com.google.firebase.storage.StorageReference ref = com.google.firebase.storage.FirebaseStorage
                .getInstance("gs://project-902f6557-8d22-4197-aa6.firebasestorage.app").getReference().child(path);
        com.google.firebase.storage.StorageMetadata metadata = new com.google.firebase.storage.StorageMetadata.Builder()
                .setContentType("image/jpeg").build();
        return ref.putBytes(jpeg, metadata).continueWithTask(upload -> {
            if (!upload.isSuccessful()) throw upload.getException();
            Map<String,Object> data = new HashMap<>();
            data.put("senderId", sender); data.put("imagePath", path); data.put("createdAt", FieldValue.serverTimestamp());
            return messageRef.set(data).addOnFailureListener(error -> ref.delete());
        });
    }
    public Task<byte[]> loadPhoto(String path) {
        return com.google.firebase.storage.FirebaseStorage.getInstance("gs://project-902f6557-8d22-4197-aa6.firebasestorage.app")
                .getReference().child(path).getBytes(3 * 1024 * 1024);
    }

    public Task<Void> removeCurrentDevice() {
        String device = android.provider.Settings.Secure.getString(
                com.google.firebase.FirebaseApp.getInstance().getApplicationContext().getContentResolver(),
                android.provider.Settings.Secure.ANDROID_ID);
        return firestore.collection("users").document(uid()).collection("devices").document(device).delete();
    }
    public void registerToken() {
        String owner = uid();
        if (owner == null) return;
        com.google.firebase.messaging.FirebaseMessaging.getInstance().getToken().addOnSuccessListener(token -> {
            if (!owner.equals(uid())) return;
            Map<String,Object> data = new HashMap<>(); data.put("token", token); data.put("updatedAt", FieldValue.serverTimestamp());
            firestore.collection("users").document(owner).collection("devices").document(android.provider.Settings.Secure.getString(
                    com.google.firebase.FirebaseApp.getInstance().getApplicationContext().getContentResolver(), android.provider.Settings.Secure.ANDROID_ID))
                    .set(data)
                    .addOnSuccessListener(unused -> android.util.Log.d("SapuMessaging", "Device push token registered."))
                    .addOnFailureListener(error -> android.util.Log.e("SapuMessaging", "Could not register device push token.", error));
        }).addOnFailureListener(error -> android.util.Log.e("SapuMessaging", "Could not retrieve device push token.", error));
    }
}
